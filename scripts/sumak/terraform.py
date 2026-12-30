#!/usr/bin/env python3
"""Ordered Terraform runner for SUMAK dev/qa/prod (SCRUM-179 part B, SCRUM-182); Python>=3.9 stdlib only.

`sumak plan <env>`/`sumak apply <env>`; caller runs `sumak check <env>` first. Per-environment names
(profile, bucket prefix, account dir, cluster, bastion tag) come from environments.py. Ordered roots
under infra/accounts/<account>/us-east-1/<env>; n8n/n8n-connectivity/alb are a later slice. `terraform init
-reconfigure -lockfile=readonly -backend-config=bucket=<derived>`; TF_DATA_DIR per account+root under
<repo>/.sumak/tf; writable plugin cache in .sumak; TF_VAR_account_id (+TF_VAR_integration_account_id for dev only);
required no-default vars wired from earlier-root outputs or read-only AWS lookups; no local
tfvars may override a derived
variable (apply refuses, naming the files); no secrets printed/passed in argv. plan: `-lock=false -detailed-exitcode`, never
writes; missing bucket->stop; upstream-not-applied->BLOCKED. apply: state bucket for BOTH accounts
(versioning, SSE-S3, public block, BucketOwnerEnforced, TLS-only; dev also its integration bucket);
one `apply <that env's account-id>`/--confirm; the bucket made here is imported into the state-backend root;
`plan -out`+summary+saved-plan; refuses destroy/replace unless --allow-destroy; stops at first
failure; plan files only under .sumak.
"""
from __future__ import annotations
import json
import logging
import os
import re
import subprocess
import sys
from typing import Callable, Dict, List, NamedTuple, Optional, Sequence
def _load_environments():
    here = os.path.dirname(os.path.abspath(__file__))
    if here not in sys.path:
        sys.path.insert(0, here)
    import environments
    return environments
envs = _load_environments()
import n8n  # noqa: E402 - same directory, on sys.path after _load_environments
import access  # noqa: E402 - same directory; valid_qa_origin validates the QA origin
REGION = envs.REGION
PROG = "sumak"
LOG = logging.getLogger("sumak.terraform")
def _log(level: int, operation: str, message: str, **fields) -> None:
    """One JSON log line (fields: level, service, operation, message, root/error_code); never secrets."""
    if LOG.isEnabledFor(level):
        rec = {"level": {logging.WARNING: "WARN"}.get(level, logging.getLevelName(level)), "service": "sumak-cli", "operation": operation, "message": message}
        rec.update(fields)
        LOG.log(level, json.dumps(rec, sort_keys=True))
INTEGRATION_PROFILE = "sumak-dev-integration"
DEV_PROFILE = envs.ENVIRONMENTS["dev"].aws_profile
DEV_DIR_REL = envs.ENVIRONMENTS["dev"].account_dir_rel
ROOTS, EXCLUDED_ROOTS = envs.ROOTS, envs.EXCLUDED_ROOTS  # ordered; later slice
STATE_KEY = envs.ENVIRONMENTS["dev"].state_key.replace("{env}", "dev")
UPSTREAM = {"network-boundaries": ("network",), "bastion": ("network",), "eks": ("network",),
            "alb": ("network-boundaries",), "n8n": ("network", "eks"), "n8n-connectivity": ("network",),
            "admin-access": ("eks", "bastion"), "postgresql": ("network", "eks", "bastion")}
LAB_EKS_CLUSTER_ROLE, LAB_EKS_NODE_ROLE = "LabEksClusterRole", "LabEksNodeRole"
BASTION_NAME_TAG, CLUSTER_NAME = envs.ENVIRONMENTS["dev"].bastion_name_tag, envs.ENVIRONMENTS["dev"].cluster_name
NO_CHANGES, CHANGES, BLOCKED_S, ERROR, APPLIED = "no-changes", "changes", "blocked", "error", "applied"
class TerraformError(Exception):
    """Fatal configuration or execution error."""
class Blocked(Exception):
    """Upstream state not applied."""
class CommandResult(NamedTuple):
    returncode: int
    stdout: str
    stderr: str
Runner = Callable[[List[str], Dict[str, str]], CommandResult]
Reporter = Callable[[str], None]
def default_runner(argv: List[str], env: Dict[str, str]) -> CommandResult:
    c = subprocess.run(argv, env=env, stdin=subprocess.DEVNULL, capture_output=True, text=True, check=False)
    return CommandResult(c.returncode, c.stdout or "", c.stderr or "")
def _redact(msg: str, secrets: Sequence[str]) -> str:
    for s in secrets:
        if s: msg = msg.replace(s, "[REDACTED]")
    return msg
class Ctx(NamedTuple):
    repo_root: str
    account_id: str
    integration_account_id: str
    account_dir: str
    plugin_cache_dir: str
    bucket: str
    env_base: Dict[str, str]
    runner: Runner
    emit: Reporter
    secrets: Sequence[str]
    environment: "envs.Environment" = envs.ENVIRONMENTS["dev"]
def state_bucket_name(prefix: str, account_id: str) -> str:
    return prefix + "-tfstate-" + account_id + "-" + REGION
def _aws(ctx: Ctx, profile: str, args: Sequence[str]) -> CommandResult:
    try:
        return ctx.runner(["aws", "--profile", profile, "--region", REGION, "--output", "json", *args], dict(ctx.env_base))
    except Exception as exc:
        return CommandResult(1, "", str(exc))
def _aws_json(ctx: Ctx, profile: str, args: Sequence[str], what: str) -> dict:
    res = _aws(ctx, profile, args)
    if res.returncode != 0:
        raise TerraformError(what + ": AWS CLI exited with status " + str(res.returncode))
    try:
        payload = json.loads(res.stdout or "")
    except ValueError:
        raise TerraformError(what + ": invalid JSON from AWS CLI")
    if not isinstance(payload, dict):
        raise TerraformError(what + ": unexpected JSON shape from AWS CLI")
    return payload
def _tls_only_policy(bucket: str) -> str:
    arn = "arn:aws:s3:::" + bucket
    stmt = {"Sid": "DenyInsecureTransport", "Effect": "Deny", "Principal": "*", "Action": "s3:*",
            "Resource": [arn, arn + "/*"], "Condition": {"Bool": {"aws:SecureTransport": "false"}}}
    return json.dumps({"Version": "2012-10-17", "Statement": [stmt]})
DERIVED_VARS = {"bastion": ("existing_running_ec2_count", "existing_running_vcpu_count"),
                "n8n": ("vpc_id", "subnet_id", "n8n_image_digests"),
                "eks": ("cluster_role_arn", "node_role_arn", "private_subnet_ids", "availability_zones"),
                "postgresql": ("vpc_id", "private_data_subnet_ids", "identity_service_security_group_id",
                               "config_service_security_group_id", "admin_security_group_id")}
def qa_origin_host(env_def: "envs.Environment", env_base: Dict[str, str]) -> str:
    """Host of SUMAK_QA_WEB_ORIGIN (QA only) for the self-signed certificate SAN; empty when unset or invalid."""
    origin = (env_base.get("SUMAK_QA_WEB_ORIGIN") or "").strip() if env_def.name == "qa" else ""
    if not origin:
        return ""
    if not access.valid_qa_origin(origin):
        _log(logging.WARNING, "qa_origin_host", "SUMAK_QA_WEB_ORIGIN is not a valid QA origin; certificate SAN not extended", error_code="invalid_qa_origin")
        return ""
    return origin[len("https://"):]
def derived_vars(env_def: "envs.Environment", root: str, env_base: Dict[str, str]) -> set:
    """Variables this run sets through TF_VAR_* for one root; a tfvars file would silently win over them."""
    names = {"account_id", *DERIVED_VARS.get(root, ())}
    if env_def.needs_integration_account:
        names.add("integration_account_id")
    if root == "alb" and (env_base.get(env_def.certificate_arn_key) or "").strip():
        names.add("certificate_arn")
    if root == "alb" and qa_origin_host(env_def, env_base):
        names.add("additional_dns_names")
    return names
_TFVARS_NOISE = re.compile(r'<<-?(\w+)\n.*?\n[ \t]*\1\b|"(?:\\.|[^"\\\n])*"|/\*.*?\*/|(?:#|//)[^\n]*', re.S)
_TFVARS_KEY = re.compile(r"\s*([A-Za-z_][A-Za-z0-9_-]*)\s*=(?!=)")
def _tfvars_keys(path: str) -> set:
    """Top-level variable names assigned in a tfvars file (HCL or JSON); values are never returned."""
    try:
        with open(path, "r", encoding="utf-8") as fh:
            text = fh.read()
        if path.endswith(".json"):
            return set(json.loads(text))
    except (OSError, ValueError, TypeError):
        raise TerraformError("cannot read variable file " + path + "; fix it or move it out of the root")
    keys, depth = set(), 0
    for line in _TFVARS_NOISE.sub('""', text).splitlines():
        match = _TFVARS_KEY.match(line) if depth == 0 else None
        if match:
            keys.add(match.group(1))
        depth += sum(line.count(c) for c in "{[(") - sum(line.count(c) for c in "}])")
    return keys
def tfvars_overrides(repo_root: str, env_def: "envs.Environment", env_base: Dict[str, str]) -> List[str]:
    """'<file> (<variables>)' for every auto-loaded tfvars file that overrides a derived variable."""
    found: List[str] = []
    for root in env_def.roots:
        directory = os.path.join(repo_root, env_def.account_dir_rel, root)
        for name in sorted(os.listdir(directory)) if os.path.isdir(directory) else ():
            if name in ("terraform.tfvars", "terraform.tfvars.json") or name.endswith((".auto.tfvars", ".auto.tfvars.json")):
                clash = _tfvars_keys(os.path.join(directory, name)) & derived_vars(env_def, root, env_base)
                if clash:
                    found.append(os.path.join(env_def.account_dir_rel, root, name) + " (" + ", ".join(sorted(clash)) + ")")
    return found
def check_tfvars_overrides(repo_root: str, env_def: "envs.Environment", env_base: Dict[str, str]) -> None:
    found = tfvars_overrides(repo_root, env_def, env_base)
    if found:
        _log(logging.ERROR, "tfvars_check", "local tfvars override derived variables", environment=env_def.name,
             error_code="tfvars_override", files=len(found))
        raise TerraformError("refusing to apply: local variable files override values the CLI derives (Terraform "
                             "prefers the file over TF_VAR_*): " + "; ".join(found) + ". Move those files out of the root "
                             "or remove those variables, then rerun; nothing was changed")
def ensure_state_bucket(ctx: Ctx, profile: str, bucket: str, create: bool) -> None:
    if _aws(ctx, profile, ["s3api", "head-bucket", "--bucket", bucket]).returncode == 0:
        return
    if not create:
        raise TerraformError("state bucket " + bucket + " does not exist; plan never writes - run apply first")
    J = json.dumps
    steps = [
        ["s3api", "create-bucket", "--bucket", bucket, "--region", REGION],  # us-east-1: no LocationConstraint
        ["s3api", "put-bucket-versioning", "--bucket", bucket, "--versioning-configuration", "Status=Enabled"],
        ["s3api", "put-bucket-encryption", "--bucket", bucket, "--server-side-encryption-configuration",
         J({"Rules": [{"ApplyServerSideEncryptionByDefault": {"SSEAlgorithm": "AES256"}}]})],
        ["s3api", "put-public-access-block", "--bucket", bucket, "--public-access-block-configuration",
         "BlockPublicAcls=true,IgnorePublicAcls=true,BlockPublicPolicy=true,RestrictPublicBuckets=true"],
        ["s3api", "put-bucket-ownership-controls", "--bucket", bucket, "--ownership-controls", J({"Rules": [{"ObjectOwnership": "BucketOwnerEnforced"}]})],
        ["s3api", "put-bucket-policy", "--bucket", bucket, "--policy", _tls_only_policy(bucket)],
    ]
    for args in steps:
        if _aws(ctx, profile, args).returncode != 0:
            raise TerraformError("state bucket " + bucket + ": " + args[1] + " failed")
    ctx.emit("OK created state bucket " + bucket)
def remote_state(ctx: Ctx, root: str) -> Optional[dict]:
    res = _aws(ctx, ctx.environment.aws_profile, ["s3", "cp", "s3://" + ctx.bucket + "/" + ctx.environment.state_key_for(root), "-"])
    if res.returncode != 0:
        return None
    try:
        data = json.loads(res.stdout or "")
    except ValueError:
        return None
    return data if isinstance(data, dict) else None
def upstream_outputs(ctx: Ctx, upstream: str) -> dict:
    state = remote_state(ctx, upstream)
    if state is None:
        raise Blocked("upstream root '" + upstream + "' is not applied (no remote state in " + ctx.bucket + ")")
    outputs = state.get("outputs")
    if not isinstance(outputs, dict):
        raise Blocked("upstream root '" + upstream + "' has no outputs")
    return outputs
def _out(outputs: dict, key: str, upstream: str):
    if key not in outputs or outputs[key].get("value") is None:
        raise Blocked("upstream root '" + upstream + "' has no output '" + key + "'")
    return outputs[key]["value"]
def check_upstreams(ctx: Ctx, root: str) -> None:
    for upstream in UPSTREAM.get(root, ()):
        upstream_outputs(ctx, upstream)
def _subnet_az_pairs(ctx: Ctx, subnet_ids: Sequence[str]) -> List[List[str]]:
    if not subnet_ids:
        raise Blocked("no application subnets in network outputs")
    payload = _aws_json(ctx, ctx.environment.aws_profile, ["ec2", "describe-subnets", "--subnet-ids", *subnet_ids], "ec2 describe-subnets")
    az = {s.get("SubnetId"): s.get("AvailabilityZone") for s in payload.get("Subnets", [])}
    pairs = sorted([[s, az[s]] for s in subnet_ids if az.get(s)], key=lambda p: p[1])
    if len(pairs) != len(subnet_ids):
        raise TerraformError("could not resolve availability zones for all subnets")
    return pairs
def _find_lab_role(ctx: Ctx, marker: str) -> str:
    for role in _aws_json(ctx, ctx.environment.aws_profile, ["iam", "list-roles"], "iam list-roles").get("Roles", []):
        if isinstance(role, dict) and marker in role.get("RoleName", ""):
            return role.get("Arn") or "arn:aws:iam::" + ctx.account_id + ":role" + role.get("Path", "/") + role.get("RoleName", "")
    raise TerraformError("no IAM role whose name contains " + marker)
def _is_bastion(instance: dict, ctx_tag: str = BASTION_NAME_TAG) -> bool:
    return any(t.get("Key") == "Name" and t.get("Value") == ctx_tag for t in instance.get("Tags", []) or [])
def bastion_counts(ctx: Ctx) -> Dict[str, int]:
    """Observed running instances/vCPU in DEV, excluding the bastion itself."""
    payload = _aws_json(ctx, ctx.environment.aws_profile, ["ec2", "describe-instances"], "ec2 describe-instances")
    insts = [i for r in payload.get("Reservations", []) for i in r.get("Instances", [])
             if (i.get("State") or {}).get("Name") == "running" and not _is_bastion(i, ctx.environment.bastion_name_tag)]
    vcpu = 0
    for i in insts:
        opts = i.get("CpuOptions") or {}
        if opts.get("CoreCount") and opts.get("ThreadsPerCore"):
            vcpu += int(opts["CoreCount"]) * int(opts["ThreadsPerCore"])
        else:
            info = _aws_json(ctx, ctx.environment.aws_profile, ["ec2", "describe-instance-types", "--instance-types", i.get("InstanceType", "")],
                             "ec2 describe-instance-types").get("InstanceTypes", [{}])
            vcpu += int((info[0].get("VCpuInfo") or {}).get("DefaultVCpus") or 1)
    return {"existing_running_ec2_count": len(insts), "existing_running_vcpu_count": vcpu}
def cluster_security_group_id(ctx: Ctx) -> str:
    cluster = _aws_json(ctx, ctx.environment.aws_profile, ["eks", "describe-cluster", "--name", ctx.environment.cluster_name], "eks describe-cluster").get("cluster", {})
    sg = (cluster.get("resourcesVpcConfig") or {}).get("clusterSecurityGroupId")
    if not sg:
        raise Blocked("EKS cluster '" + ctx.environment.cluster_name + "' has no cluster security group id; is eks applied?")
    return sg
def wire_vars(ctx: Ctx, root: str) -> Dict[str, str]:
    """Extra TF_VAR_* for every required variable without a default."""
    extra: Dict[str, str] = {}
    _log(logging.DEBUG, "wire_vars", "deriving variables", root=root, environment=ctx.environment.name)
    check_upstreams(ctx, root)
    if root == "alb":
        arn = (ctx.env_base.get(ctx.environment.certificate_arn_key) or "").strip()
        if arn:
            _log(logging.INFO, "wire_vars", "using supplied certificate ARN", root=root, certificate_source="supplied")
            extra = {"TF_VAR_certificate_arn": arn}
        else:  # SCRUM-286: the alb module generates and imports a self-signed certificate
            _log(logging.INFO, "wire_vars", "no certificate ARN; alb will use a self-signed certificate (browsers warn)",
                 root=root, certificate_source="self_signed", env_var=ctx.environment.certificate_arn_key)
        host = qa_origin_host(ctx.environment, ctx.env_base)
        if host:  # SCRUM-420: the Android APK checks the SAN against the host it actually calls
            _log(logging.INFO, "wire_vars", "adding the public QA host to the self-signed certificate SAN", root=root)
            extra["TF_VAR_additional_dns_names"] = json.dumps([host])
    if root == "n8n":  # SCRUM-300: public subnet of the environment VPC; {} digests = pinned references of the module
        net = upstream_outputs(ctx, "network")
        public = _out(net, "subnet_ids_by_tier", "network").get("public") or {}
        if not public:
            raise Blocked("no public subnets in network outputs")
        extra = {"TF_VAR_vpc_id": _out(net, "vpc_id", "network"), "TF_VAR_subnet_id": sorted(public.values())[0],
                 "TF_VAR_n8n_image_digests": json.dumps(n8n.load_digests(ctx.repo_root, ctx.environment.name), sort_keys=True)}
    elif root == "bastion":
        c = bastion_counts(ctx)
        extra = {"TF_VAR_existing_running_ec2_count": str(c["existing_running_ec2_count"]),
                 "TF_VAR_existing_running_vcpu_count": str(c["existing_running_vcpu_count"])}
    elif root == "eks":
        n = upstream_outputs(ctx, "network")
        tier = _out(n, "subnet_ids_by_tier", "network").get("application") or {}
        pairs = _subnet_az_pairs(ctx, sorted(tier.values()))
        extra = {"TF_VAR_cluster_role_arn": _find_lab_role(ctx, LAB_EKS_CLUSTER_ROLE),
                 "TF_VAR_node_role_arn": _find_lab_role(ctx, LAB_EKS_NODE_ROLE),
                 "TF_VAR_private_subnet_ids": json.dumps([p[0] for p in pairs]),
                 "TF_VAR_availability_zones": json.dumps([p[1] for p in pairs])}
    elif root == "postgresql":
        n = upstream_outputs(ctx, "network")
        sg = cluster_security_group_id(ctx)
        data = _out(n, "subnet_ids_by_tier", "network").get("data") or {}
        extra = {"TF_VAR_vpc_id": _out(n, "vpc_id", "network"),
                 "TF_VAR_private_data_subnet_ids": json.dumps(sorted(data.values())),
                 "TF_VAR_identity_service_security_group_id": sg, "TF_VAR_config_service_security_group_id": sg,
                 "TF_VAR_admin_security_group_id": _out(upstream_outputs(ctx, "bastion"), "bastion_security_group_id", "bastion")}
    return extra
ROOT_VARS = {"bastion": "existing_running_ec2_count/existing_running_vcpu_count",
             "eks": "cluster_role_arn/node_role_arn/private_subnet_ids/availability_zones",
             "postgresql": "vpc_id/private_data_subnet_ids/*_security_group_id", "alb": "certificate_arn (optional)",
             "n8n": "vpc_id/subnet_id/n8n_image_digests"}
def _wire_or_name(ctx: Ctx, root: str) -> Dict[str, str]:
    """wire_vars, but lookup failures name the root and its variables (SCRUM-285); Blocked stays Blocked."""
    try:
        return wire_vars(ctx, root)
    except Blocked:
        _log(logging.WARN, "wire_vars", "upstream not applied", root=root, error_code="blocked")
        raise
    except TerraformError as exc:
        _log(logging.ERROR, "wire_vars", "variable derivation failed", root=root, error_code="lookup_failed")
        if str(exc).startswith("root '"):
            raise
        raise TerraformError("root '" + root + "', variable(s) " + ROOT_VARS.get(root, "?") + ": " + str(exc))
def _tf_env(ctx: Ctx, root: str, extra: Dict[str, str]) -> Dict[str, str]:
    env = {k: v for k, v in ctx.env_base.items() if not k.startswith("TF_VAR_")}
    env.pop("TF_DATA_DIR", None)
    data_dir = os.path.join(ctx.account_dir, root)
    os.makedirs(data_dir, exist_ok=True)
    env.update(TF_DATA_DIR=data_dir, TF_PLUGIN_CACHE_DIR=ctx.plugin_cache_dir, TF_INPUT="0", TF_IN_AUTOMATION="1",
               TF_VAR_account_id=ctx.account_id)
    if ctx.environment.needs_integration_account:  # qa/prod have no integration account
        env.update(TF_VAR_integration_account_id=ctx.integration_account_id)
    env.update(extra)
    return env
def _tf(ctx: Ctx, root: str, args: Sequence[str], env: Dict[str, str]) -> CommandResult:
    try:
        return ctx.runner(["terraform", "-chdir=" + os.path.join(ctx.repo_root, ctx.environment.account_dir_rel, root), *args], dict(env))
    except Exception as exc:
        return CommandResult(1, "", str(exc))
def _init(ctx: Ctx, root: str, env: Dict[str, str]) -> CommandResult:
    return _tf(ctx, root, ["init", "-reconfigure", "-lockfile=readonly", "-input=false", "-no-color", "-backend-config=bucket=" + ctx.bucket], env)
def _detail(res: CommandResult, secrets: Sequence[str]) -> str:
    lines = (res.stderr or res.stdout or "").strip().splitlines()
    return _redact(lines[-1] if lines else "exit " + str(res.returncode), secrets)
def _counts(show: dict) -> Dict[str, int]:
    c = dict(add=0, change=0, destroy=0, replace=0, total=0, destructive=0)
    for rc in show.get("resource_changes", []):
        a = (rc.get("change") or {}).get("actions") or []
        if not a or a in (["no-op"], ["read"]):
            continue
        c["total"] += 1
        if "delete" in a and "create" in a:
            c["replace"] += 1
        elif "delete" in a:
            c["destroy"] += 1
        elif "create" in a:
            c["add"] += 1
        elif "update" in a:
            c["change"] += 1
    c["destructive"] = c["destroy"] + c["replace"]
    return c
def _show_json(ctx: Ctx, root: str, planfile: str, env: Dict[str, str]) -> dict:
    res = _tf(ctx, root, ["show", "-json", planfile], env)
    if res.returncode != 0:
        raise TerraformError("terraform show failed: " + _detail(res, ctx.secrets))
    try:
        return json.loads(res.stdout or "")
    except ValueError:
        raise TerraformError("invalid JSON from terraform show")
def run_plan_root(ctx: Ctx, root: str) -> str:
    env = _tf_env(ctx, root, _wire_or_name(ctx, root))
    init = _init(ctx, root, env)
    if init.returncode != 0:
        raise TerraformError("terraform init failed: " + _detail(init, ctx.secrets))
    res = _tf(ctx, root, ["plan", "-lock=false", "-detailed-exitcode", "-input=false", "-no-color"], env)
    if res.returncode == 0:
        return NO_CHANGES
    if res.returncode == 2:
        return CHANGES
    raise TerraformError("terraform plan failed: " + _detail(res, ctx.secrets))
STATE_BACKEND_ROOT = "state-backend"
STATE_BUCKET_ADDRESS = "module.state_backend.awscc_s3_bucket.this"
STATE_POLICY_ADDRESS = "module.state_backend.aws_s3_bucket_policy.this"
def adopt_state_bucket(ctx: Ctx, env: Dict[str, str]) -> None:
    """Import the bucket made by ensure_state_bucket into the state-backend root, so apply does not create it again.
    Idempotent: only addresses missing from the state are imported; the policy only when the bucket has one."""
    listed = _tf(ctx, STATE_BACKEND_ROOT, ["state", "list"], env)
    if listed.returncode != 0 and "No state file was found" not in listed.stderr:
        _log(logging.ERROR, "adopt_state_bucket", "cannot list state", root=STATE_BACKEND_ROOT, error_code="state_list_failed")
        raise TerraformError("terraform state list failed: " + _detail(listed, ctx.secrets))
    managed = set(listed.stdout.split()) if listed.returncode == 0 else set()
    wanted = [STATE_BUCKET_ADDRESS]
    if STATE_POLICY_ADDRESS not in managed and _aws(ctx, ctx.environment.aws_profile,
                                                    ["s3api", "get-bucket-policy", "--bucket", ctx.bucket]).returncode == 0:
        wanted.append(STATE_POLICY_ADDRESS)
    for address in wanted:
        if address in managed:
            _log(logging.DEBUG, "adopt_state_bucket", "already managed", address=address)
            continue
        res = _tf(ctx, STATE_BACKEND_ROOT, ["import", "-input=false", "-no-color", address, ctx.bucket], env)
        if res.returncode != 0:
            _log(logging.ERROR, "adopt_state_bucket", "import failed", address=address, error_code="import_failed")
            raise TerraformError("terraform import of " + address + " failed: " + _detail(res, ctx.secrets))
        _log(logging.INFO, "adopt_state_bucket", "imported into state", address=address)
        ctx.emit("OK imported " + address + " into the " + STATE_BACKEND_ROOT + " state")
def run_apply_root(ctx: Ctx, root: str, allow_destroy: bool) -> str:
    env = _tf_env(ctx, root, _wire_or_name(ctx, root))
    init = _init(ctx, root, env)
    if init.returncode != 0:
        raise TerraformError("terraform init failed: " + _detail(init, ctx.secrets))
    if root == STATE_BACKEND_ROOT:
        adopt_state_bucket(ctx, env)
    plandir = os.path.join(ctx.account_dir, root)
    os.makedirs(plandir, exist_ok=True)
    planfile = os.path.join(plandir, "sumak.tfplan")  # plan files only under .sumak
    if os.path.exists(planfile):
        os.remove(planfile)
    plan = _tf(ctx, root, ["plan", "-input=false", "-no-color", "-out=" + planfile], env)
    if plan.returncode != 0:
        raise TerraformError("terraform plan failed: " + _detail(plan, ctx.secrets))
    counts = _counts(_show_json(ctx, root, planfile, env))
    ctx.emit("  plan " + root + ": +%d ~%d -%d replace=%d total=%d" %
             (counts["add"], counts["change"], counts["destroy"], counts["replace"], counts["total"]))
    if counts["destructive"] and not allow_destroy:
        raise TerraformError("plan for '" + root + "' destroys or replaces " + str(counts["destructive"]) + " resource(s); refusing to apply without --allow-destroy")
    applied = _tf(ctx, root, ["apply", "-input=false", "-no-color", planfile], env)
    if applied.returncode != 0:
        raise TerraformError("terraform apply failed: " + _detail(applied, ctx.secrets))
    return APPLIED
def run_destroy_root(ctx: Ctx, root: str) -> str:
    """`terraform destroy` of ONE root for `sumak down` (SCRUM-293); the caller owns the account confirmation."""
    env = _tf_env(ctx, root, _wire_or_name(ctx, root))
    init = _init(ctx, root, env)
    if init.returncode != 0:
        raise TerraformError("terraform init failed: " + _detail(init, ctx.secrets))
    res = _tf(ctx, root, ["destroy", "-auto-approve", "-input=false", "-no-color"], env)
    if res.returncode != 0:
        raise TerraformError("terraform destroy failed for '" + root + "': " + _detail(res, ctx.secrets))
    return "destroyed"
def build_ctx(environment: str, account_id: str, env: Dict[str, str], runner: Runner = default_runner,
              emit: Optional[Reporter] = None, repo_root: Optional[str] = None, secrets: Sequence[str] = (),
              integration_account_id: str = "") -> Ctx:
    env_def = envs.get_environment(environment)
    root = repo_root or os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
    account_dir = os.path.join(root, ".sumak", "tf", account_id)
    plugin_cache_dir = os.path.join(root, ".sumak", "plugin-cache")
    for d in (account_dir, plugin_cache_dir):
        os.makedirs(d, exist_ok=True)
    return Ctx(root, account_id, integration_account_id, account_dir, plugin_cache_dir, env_def.state_bucket(account_id),
               dict(env), runner, emit or print, tuple(secrets), env_def)
def _confirm_apply(ctx: Ctx, confirm: Optional[str], interactive: bool) -> None:
    """One `apply <account-id>` confirmation before any write."""
    expected = "apply " + ctx.account_id
    if confirm is not None:
        if confirm != ctx.account_id:
            raise TerraformError("--confirm account id mismatch for " + ctx.environment.name
                                 + "; expected '--confirm " + ctx.account_id + "'")
        return
    if not interactive:
        raise TerraformError("non-interactive session without --confirm; type '" + expected + "' at a tty or pass '--confirm " + ctx.account_id + "'")
    try:
        entered = input("Type '" + expected + "' to apply: ").strip()
    except EOFError:
        raise TerraformError("no confirmation received; aborting apply")
    if entered != expected:
        raise TerraformError("confirmation mismatch; expected '" + expected + "'; aborting apply")
def run_terraform(command: str, environment: str, *, account_id: Optional[str] = None,
                  integration_account_id: str = "", dev_account_id: Optional[str] = None,
                  env: Dict[str, str], runner: Runner = default_runner, emit: Optional[Reporter] = None,
                  repo_root: Optional[str] = None, secrets: Sequence[str] = (), allow_destroy: bool = False,
                  confirm: Optional[str] = None, interactive: Optional[bool] = None,
                  before_root: Optional[Callable[[str], None]] = None) -> int:
    """`before_root(name)` runs before each root is applied and may raise TerraformError to stop the run."""
    if command not in ("plan", "apply"):
        raise TerraformError("unknown command: " + command)
    try:
        env_def = envs.get_environment(environment)
    except ValueError as exc:
        raise TerraformError(str(exc))
    account_id = account_id or dev_account_id  # dev_account_id: backward-compatible alias
    if not account_id:
        raise TerraformError("account id for environment " + environment + " is required")
    if env_def.needs_integration_account and not integration_account_id:
        raise TerraformError("integration account id for environment " + environment + " is required")
    def _emit(msg: str) -> None:
        (emit or (lambda m: print(m)))(_redact(msg, secrets))
    root = repo_root or os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
    sumak_dir = os.path.join(root, ".sumak")
    account_dir = os.path.join(sumak_dir, "tf", account_id)
    plugin_cache_dir = os.path.join(sumak_dir, "plugin-cache")
    for d in (account_dir, plugin_cache_dir):
        os.makedirs(d, exist_ok=True)
    creating = command == "apply"
    bucket = env_def.state_bucket(account_id)
    ctx = Ctx(root, account_id, integration_account_id, account_dir, plugin_cache_dir, bucket, dict(env), runner, _emit, tuple(secrets), env_def)
    roots = env_def.roots
    _emit(PROG + " " + command + " " + environment + ": region " + REGION + "; ordered roots: " + ", ".join(roots))
    _emit("excluded (not in this environment or later slice): " + ", ".join(env_def.excluded_roots or EXCLUDED_ROOTS))
    _log(logging.INFO, "run_terraform", "start " + command, environment=environment)
    if creating:
        if interactive is None:
            interactive = sys.stdin.isatty()
        check_tfvars_overrides(root, env_def, ctx.env_base)  # before any prompt or write
        _confirm_apply(ctx, confirm, interactive)
        ensure_state_bucket(ctx, env_def.aws_profile, bucket, create=True)  # state bucket for EVERY account first
        if env_def.needs_integration_account:
            ensure_state_bucket(ctx, INTEGRATION_PROFILE, state_bucket_name("sumak-dev-integration", integration_account_id), create=True)
    else:
        for item in tfvars_overrides(root, env_def, ctx.env_base):
            _log(logging.WARN, "tfvars_check", "plan uses a file value over a derived variable", environment=environment)
            _emit("WARN " + item + " overrides derived variables; apply will refuse")
        ensure_state_bucket(ctx, env_def.aws_profile, bucket, create=False)  # plan never writes
    results: List[str] = []
    for name in roots:
        try:
            if creating and before_root:
                before_root(name)
            status = run_apply_root(ctx, name, allow_destroy=allow_destroy) if creating else run_plan_root(ctx, name)
            _emit("ROOT " + name + ": " + status)
            results.append(name + "=" + status)
        except Blocked as exc:
            _emit("ROOT " + name + ": " + BLOCKED_S + " - " + str(exc))
            results.append(name + "=" + BLOCKED_S)
            if creating:
                break
        except TerraformError as exc:
            _emit("ROOT " + name + ": " + ERROR + " - " + str(exc))
            results.append(name + "=" + ERROR)
            if creating:
                break
    stopped = len(results) < len(roots) or any(r.rsplit("=", 1)[-1] in (BLOCKED_S, ERROR) for r in results)
    if creating and len(results) < len(roots):
        _emit(PROG + " apply: stopping at first failure; not applied: " + ", ".join(roots[len(results):]))
    _emit("summary: " + (" ".join(results) if results else "(no roots)"))
    return 1 if stopped else 0
