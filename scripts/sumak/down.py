#!/usr/bin/env python3
"""`sumak down <qa|prod> --confirm <account id>` (SCRUM-293): safe, complete teardown of an environment; stdlib only.

Safety: nothing is touched unless `--confirm` equals the live STS account AND the account id in
infra/accounts-map.yaml for the environment profile (when that file records a full id). `--dry-run` only reads and
lists what would be removed. dev is never torn down by this command (its credit is consumed on purpose).

Order (reverse of `up`):
  1. kubernetes: delete Services of type LoadBalancer and every PVC (so no AWS load balancer or EBS volume is orphaned);
  2. lift deletion protection (ALB, RDS) and remove an old RDS final snapshot that would block the destroy;
  3. `terraform destroy` of the roots in reverse order. state-backend, network, ecr and ecr-platform carry
     `prevent_destroy` in their modules, so Terraform can never destroy them: they are removed with the AWS CLI instead;
  4. leftovers in the VPC: load balancers, ENIs, security groups; then ECR repositories (force: images first),
     Secrets Manager secrets (no recovery window), NAT gateways / endpoints / peering / routing / subnets / VPC,
     and last the Terraform state bucket (all object versions, then the bucket);
  5. post-down scan with the Resource Groups Tagging API (Project=SUMAK, Environment=<env>): non-empty means exit 1.

Every AWS/kubectl call goes through an injected runner (tests mock it). No secrets are read, copied or logged; the
only data removed is the synthetic data of the selected environment. KMS keys can only be scheduled for deletion by
AWS (7 days minimum), so keys in PendingDeletion are not counted as leftovers.
"""
from __future__ import annotations

import json
import logging
import os
import re
import time
from typing import Any, Callable, Dict, List, Mapping, Optional, Sequence

import access
from access import AccessError, Result, _log

PROG = "sumak"
SUPPORTED_ENVIRONMENTS = ("qa", "prod")
PROTECTED_ROOTS = ("state-backend", "network", "ecr", "ecr-platform")  # prevent_destroy in their modules
TAG_PROJECT = "SUMAK"
FULL_ID_RE = re.compile(r"^\d{12}$")
ENI_RETRIES = 12


class DownError(Exception):
    """Fatal `down` error (refusal or failed step); the message never carries secrets."""


def accounts_map_id(repo_root: str, profile: str) -> Optional[str]:
    """Full account id recorded in infra/accounts-map.yaml for `profile`, or None (missing, pending or masked)."""
    path = os.path.join(repo_root, "infra", "accounts-map.yaml")
    try:
        with open(path, "r", encoding="utf-8") as fh:
            lines = fh.read().splitlines()
    except OSError:
        return None
    current = None
    for line in lines:
        m = re.match(r"\s*(?:-\s*)?profile:\s*(\S+)", line)
        if m:
            current = m.group(1).strip("\"'")
            continue
        m = re.match(r"\s*accountId:\s*(\S+)", line)
        if m and current == profile:
            value = m.group(1).strip("\"'")
            return value if FULL_ID_RE.match(value) else None
    return None


class Teardown:
    def __init__(self, environment, account_id: str, env: Dict[str, str], repo_root: str, runner, emit, pause, redact):
        self.e, self.account_id, self.env, self.repo_root = environment, account_id, env, repo_root
        self.runner, self.emit, self.sleep, self.redact = runner, emit, pause, redact
        self.name = environment.name

    # -------------------------------------------------------------- plumbing
    def aws(self, args: Sequence[str], ok_codes=(0,), what: str = "") -> Result:
        argv = ["aws", "--profile", self.e.aws_profile, "--region", access.REGION, "--output", "json", *args]
        try:
            res = self.runner(argv, dict(self.env), None)
        except Exception:
            raise DownError((what or args[0] + " " + args[1]) + ": failed to execute the AWS CLI")
        if res.returncode not in ok_codes:
            _log(logging.ERROR, "down", "aws call failed", environment=self.name, error_code="aws_failed", call=" ".join(args[:2]))
            raise DownError((what or " ".join(args[:2])) + ": AWS CLI status " + str(res.returncode) + ": "
                            + self.redact((res.stderr or "").strip()[-200:]))
        return res

    def aws_json(self, args: Sequence[str], what: str = "") -> Any:
        res = self.aws(args, what=what)
        try:
            return json.loads(res.stdout) if (res.stdout or "").strip() else {}
        except ValueError:
            raise DownError((what or " ".join(args[:2])) + ": invalid JSON from the AWS CLI")

    def aws_try(self, args: Sequence[str]) -> Optional[Result]:
        """Best-effort call: failure is a WARN, never fatal (idempotent cleanups)."""
        try:
            res = self.runner(["aws", "--profile", self.e.aws_profile, "--region", access.REGION, "--output", "json", *args],
                              dict(self.env), None)
        except Exception:
            _log(logging.WARNING, "down", "aws call could not run", environment=self.name, call=" ".join(args[:2]))
            return None
        if res.returncode != 0:
            _log(logging.WARNING, "down", "aws call failed (ignored)", environment=self.name, call=" ".join(args[:2]),
                 status=res.returncode)
            return None
        return res

    # -------------------------------------------------------------- guard
    def guard(self, confirm: str) -> None:
        if self.name not in SUPPORTED_ENVIRONMENTS:
            raise DownError("down supports only " + "/".join(SUPPORTED_ENVIRONMENTS))
        if confirm != self.account_id:
            raise DownError("--confirm does not match the account id of " + self.name + "; nothing was changed")
        live = self.aws_json(["sts", "get-caller-identity"], "sts get-caller-identity").get("Account")
        if live != confirm:
            raise DownError("--confirm does not match the live AWS account (STS); nothing was changed")
        mapped = accounts_map_id(self.repo_root, self.e.aws_profile)
        if mapped is not None and mapped != confirm:
            raise DownError("--confirm does not match infra/accounts-map.yaml for " + self.e.aws_profile
                            + "; nothing was changed")
        _log(logging.INFO, "down", "account confirmed", environment=self.name)

    # -------------------------------------------------------------- discovery
    def tagged_arns(self) -> List[str]:
        data = self.aws_json(["resourcegroupstaggingapi", "get-resources", "--tag-filters", "Key=Project,Values=" + TAG_PROJECT,
                              "Key=Environment,Values=" + self.name], "tagged resources")
        return sorted(m["ResourceARN"] for m in data.get("ResourceTagMappingList", []))

    def vpc_id(self) -> Optional[str]:
        data = self.aws_json(["ec2", "describe-vpcs", "--filters", "Name=tag:Name,Values=" + self.e.cluster_name], "describe vpcs")
        vpcs = data.get("Vpcs", [])
        return vpcs[0]["VpcId"] if vpcs else None

    def ecr_repos(self) -> List[str]:
        data = self.aws_json(["ecr", "describe-repositories"], "describe repositories")
        prefix = "sumak/" + self.name + "/"
        return sorted(r["repositoryName"] for r in data.get("repositories", []) if r["repositoryName"].startswith(prefix))

    def secrets(self) -> List[str]:
        data = self.aws_json(["secretsmanager", "list-secrets", "--filters", "Key=name,Values=sumak/" + self.name + "/"],
                             "list secrets")
        return sorted(s["Name"] for s in data.get("SecretList", []))

    def load_balancers(self, vpc: Optional[str]) -> List[str]:
        if not vpc:
            return []
        data = self.aws_json(["elbv2", "describe-load-balancers"], "describe load balancers")
        return sorted(lb["LoadBalancerArn"] for lb in data.get("LoadBalancers", []) if lb.get("VpcId") == vpc)

    def has_cluster(self) -> bool:
        return self.aws_try(["eks", "describe-cluster", "--name", self.e.cluster_name]) is not None

    def has_rds(self) -> bool:
        return self.aws_try(["rds", "describe-db-instances", "--db-instance-identifier", access.rds_identifier(self.e)]) is not None

    def state_bucket(self) -> str:
        return self.e.state_bucket(self.account_id)

    def has_bucket(self) -> bool:
        return self.aws_try(["s3api", "head-bucket", "--bucket", self.state_bucket()]) is not None

    def destroyable_roots(self) -> List[str]:
        return [r for r in reversed(self.e.roots) if r not in PROTECTED_ROOTS]

    def plan_lines(self) -> List[str]:
        vpc = self.vpc_id()
        lines = ["kubernetes: delete Services of type LoadBalancer and PVCs (cluster present: " + str(self.has_cluster()) + ")",
                 "lift deletion protection: ALB " + self.e.cluster_name + ", RDS " + access.rds_identifier(self.e)
                 + " (present: " + str(self.has_rds()) + ")",
                 "terraform destroy (reverse order): " + ", ".join(self.destroyable_roots()),
                 "load balancers in VPC " + str(vpc) + ": " + (", ".join(self.load_balancers(vpc)) or "none"),
                 "ECR repositories to delete (with images): " + (", ".join(self.ecr_repos()) or "none"),
                 "Secrets Manager secrets to delete without recovery: " + (", ".join(self.secrets()) or "none"),
                 "AWS CLI removal of protected roots (" + ", ".join(PROTECTED_ROOTS) + "): VPC " + str(vpc)
                 + ", NAT, endpoints, ENIs, security groups, state bucket " + self.state_bucket() + " (present: "
                 + str(self.has_bucket()) + ")"]
        arns = self.tagged_arns()
        lines.append("tagged resources now (" + str(len(arns)) + "): " + (", ".join(arns[:20]) + (" ..." if len(arns) > 20 else "")
                                                                          if arns else "none"))
        return lines

    # -------------------------------------------------------------- steps
    def kubernetes(self, repo_root: str, **tunnel_kwargs) -> None:
        if not self.has_cluster():
            _log(logging.INFO, "down_k8s", "no cluster; skipped", environment=self.name)
            self.emit("down " + self.name + ": no EKS cluster, kubernetes step skipped")
            return
        try:
            with access.terminate_on_signals(), access.eks_access(self.e, repo_root, self.env, self.runner, **tunnel_kwargs) as eks:
                kenv = dict(self.env, KUBECONFIG=eks["kubeconfig"])
                res = self.runner(["kubectl", "get", "svc", "--all-namespaces", "-o", "json"], kenv, None)
                if res.returncode != 0:
                    raise DownError("kubectl get svc failed (status " + str(res.returncode) + ")")
                items = json.loads(res.stdout or "{}").get("items", [])
                lbs = [(i["metadata"]["namespace"], i["metadata"]["name"]) for i in items if i.get("spec", {}).get("type") == "LoadBalancer"]
                for ns, svc in lbs:
                    d = self.runner(["kubectl", "delete", "svc", svc, "--namespace", ns, "--wait=true", "--timeout=300s"], kenv, None)
                    if d.returncode != 0:
                        raise DownError("kubectl delete svc " + ns + "/" + svc + " failed (status " + str(d.returncode) + ")")
                    _log(logging.INFO, "down_k8s", "load balancer service deleted", environment=self.name, namespace=ns)
                p = self.runner(["kubectl", "delete", "pvc", "--all", "--all-namespaces", "--wait=true", "--timeout=300s"], kenv, None)
                if p.returncode != 0:
                    _log(logging.WARNING, "down_k8s", "pvc deletion did not finish cleanly", environment=self.name, status=p.returncode)
                self.emit("down " + self.name + ": kubernetes load balancer services deleted: " + str(len(lbs)))
        except (AccessError, ValueError) as exc:
            raise DownError("kubernetes cleanup: " + self.redact(str(exc)))

    def lift_protection(self, vpc: Optional[str]) -> None:
        for arn in self.load_balancers(vpc):
            self.aws(["elbv2", "modify-load-balancer-attributes", "--load-balancer-arn", arn, "--attributes",
                      "Key=deletion_protection.enabled,Value=false"], what="lift ALB deletion protection")
            _log(logging.INFO, "down", "ALB deletion protection lifted", environment=self.name)
        if self.has_rds():
            self.aws(["rds", "modify-db-instance", "--db-instance-identifier", access.rds_identifier(self.e),
                      "--no-deletion-protection", "--apply-immediately"], what="lift RDS deletion protection")
            _log(logging.INFO, "down", "RDS deletion protection lifted", environment=self.name)
        self.emit("down " + self.name + ": deletion protection lifted")

    def delete_final_snapshot(self) -> None:
        snap = access.rds_identifier(self.e) + "-final"
        if self.aws_try(["rds", "delete-db-snapshot", "--db-snapshot-identifier", snap]) is not None:
            _log(logging.INFO, "down", "RDS final snapshot deleted (synthetic data)", environment=self.name)

    def terraform(self, tf_destroy: Callable[[str], Any]) -> None:
        for root in self.destroyable_roots():
            _log(logging.INFO, "down_terraform", "destroy start", environment=self.name, root=root)
            try:
                tf_destroy(root)
            except Exception as exc:  # noqa: BLE001
                _log(logging.ERROR, "down_terraform", "destroy failed", environment=self.name, root=root, error_code="destroy_failed")
                raise DownError("terraform destroy of '" + root + "' failed: " + self.redact(str(exc))
                                + " (rerun `sumak down` after fixing; completed roots are already gone)")
            self.emit("down " + self.name + ": terraform root destroyed: " + root)

    def delete_load_balancers(self, vpc: Optional[str]) -> None:
        for arn in self.load_balancers(vpc):  # leftover ALBs/NLBs (e.g. created by a controller)
            self.aws_try(["elbv2", "modify-load-balancer-attributes", "--load-balancer-arn", arn, "--attributes",
                          "Key=deletion_protection.enabled,Value=false"])
            self.aws(["elbv2", "delete-load-balancer", "--load-balancer-arn", arn], what="delete load balancer")
            _log(logging.INFO, "down", "leftover load balancer deleted", environment=self.name)

    def delete_enis_and_sgs(self, vpc: str) -> None:
        for attempt in range(ENI_RETRIES):
            enis = self.aws_json(["ec2", "describe-network-interfaces", "--filters", "Name=vpc-id,Values=" + vpc], "describe ENIs")
            enis = enis.get("NetworkInterfaces", [])
            if not enis:
                break
            for eni in enis:
                if eni.get("Status") == "available":
                    self.aws_try(["ec2", "delete-network-interface", "--network-interface-id", eni["NetworkInterfaceId"]])
                elif eni.get("Attachment", {}).get("AttachmentId") and not eni.get("Attachment", {}).get("DeleteOnTermination", True) \
                        and eni.get("InterfaceType") == "interface":
                    self.aws_try(["ec2", "detach-network-interface", "--attachment-id", eni["Attachment"]["AttachmentId"], "--force"])
            if attempt == ENI_RETRIES - 1:
                _log(logging.WARNING, "down", "ENIs still present after retries", environment=self.name, count=len(enis))
            self.sleep(10)
        sgs = self.aws_json(["ec2", "describe-security-groups", "--filters", "Name=vpc-id,Values=" + vpc], "describe security groups")
        sgs = [g for g in sgs.get("SecurityGroups", []) if g["GroupName"] != "default"]
        for g in sgs:  # cross references between groups block deletion: drop every rule first
            if g.get("IpPermissions"):
                self.aws_try(["ec2", "revoke-security-group-ingress", "--group-id", g["GroupId"], "--ip-permissions",
                              json.dumps(g["IpPermissions"])])
            if g.get("IpPermissionsEgress"):
                self.aws_try(["ec2", "revoke-security-group-egress", "--group-id", g["GroupId"], "--ip-permissions",
                              json.dumps(g["IpPermissionsEgress"])])
        for g in sgs:
            self.aws(["ec2", "delete-security-group", "--group-id", g["GroupId"]], what="delete security group " + g["GroupId"])
        self.emit("down " + self.name + ": ENIs and security groups cleaned: " + str(len(sgs)) + " group(s)")

    def delete_ecr(self) -> None:
        repos = self.ecr_repos()
        for r in repos:
            self.aws(["ecr", "delete-repository", "--repository-name", r, "--force"], what="delete ECR repository")  # --force removes images
            _log(logging.INFO, "down", "ECR repository emptied and deleted", environment=self.name)
        self.emit("down " + self.name + ": ECR repositories deleted: " + str(len(repos)))

    def delete_secrets(self) -> None:
        names = self.secrets()
        for n in names:
            self.aws(["secretsmanager", "delete-secret", "--secret-id", n, "--force-delete-without-recovery"], what="delete secret")
        self.emit("down " + self.name + ": secrets deleted without recovery window: " + str(len(names)))

    def delete_network(self, vpc: str) -> None:
        nats = self.aws_json(["ec2", "describe-nat-gateways", "--filter", "Name=vpc-id,Values=" + vpc, "Name=state,Values=available,pending,failed"],
                             "describe NAT gateways").get("NatGateways", [])
        alloc = [a["AllocationId"] for n in nats for a in n.get("NatGatewayAddresses", []) if a.get("AllocationId")]
        for n in nats:
            self.aws(["ec2", "delete-nat-gateway", "--nat-gateway-id", n["NatGatewayId"]], what="delete NAT gateway")
        if nats:
            self.aws(["ec2", "wait", "nat-gateway-deleted", "--nat-gateway-ids", *[n["NatGatewayId"] for n in nats]], what="wait NAT gateways")
        for a in alloc:
            self.aws_try(["ec2", "release-address", "--allocation-id", a])
        eps = self.aws_json(["ec2", "describe-vpc-endpoints", "--filters", "Name=vpc-id,Values=" + vpc],
                            "describe endpoints").get("VpcEndpoints", [])
        if eps:
            self.aws(["ec2", "delete-vpc-endpoints", "--vpc-endpoint-ids", *[x["VpcEndpointId"] for x in eps]], what="delete endpoints")
        peers = self.aws_json(["ec2", "describe-vpc-peering-connections", "--filters", "Name=requester-vpc-info.vpc-id,Values=" + vpc],
                              "describe peering").get("VpcPeeringConnections", [])
        for p in peers:
            if p.get("Status", {}).get("Code") not in ("deleted", "deleting", "rejected", "failed", "expired"):
                self.aws_try(["ec2", "delete-vpc-peering-connection", "--vpc-peering-connection-id", p["VpcPeeringConnectionId"]])
        self.delete_enis_and_sgs(vpc)  # endpoints/NAT own ENIs: clean again now that they are gone
        igws = self.aws_json(["ec2", "describe-internet-gateways", "--filters", "Name=attachment.vpc-id,Values=" + vpc],
                             "describe IGWs").get("InternetGateways", [])
        for g in igws:
            self.aws(["ec2", "detach-internet-gateway", "--internet-gateway-id", g["InternetGatewayId"], "--vpc-id", vpc], what="detach IGW")
            self.aws(["ec2", "delete-internet-gateway", "--internet-gateway-id", g["InternetGatewayId"]], what="delete IGW")
        rts = self.aws_json(["ec2", "describe-route-tables", "--filters", "Name=vpc-id,Values=" + vpc], "describe route tables").get("RouteTables", [])
        for rt in rts:
            if any(a.get("Main") for a in rt.get("Associations", [])):
                continue
            for a in rt.get("Associations", []):
                self.aws_try(["ec2", "disassociate-route-table", "--association-id", a["RouteTableAssociationId"]])
            self.aws(["ec2", "delete-route-table", "--route-table-id", rt["RouteTableId"]], what="delete route table")
        subs = self.aws_json(["ec2", "describe-subnets", "--filters", "Name=vpc-id,Values=" + vpc], "describe subnets").get("Subnets", [])
        for s in subs:
            self.aws(["ec2", "delete-subnet", "--subnet-id", s["SubnetId"]], what="delete subnet")
        self.aws(["ec2", "delete-vpc", "--vpc-id", vpc], what="delete VPC")
        _log(logging.INFO, "down", "VPC deleted", environment=self.name)
        self.emit("down " + self.name + ": network deleted (NAT " + str(len(nats)) + ", endpoints " + str(len(eps)) + ", subnets " + str(len(subs)) + ")")

    def delete_volumes(self) -> None:
        vols = self.aws_json(["ec2", "describe-volumes", "--filters", "Name=status,Values=available",
                              "Name=tag-key,Values=kubernetes.io/created-for/pvc/name"], "describe volumes").get("Volumes", [])
        for v in vols:
            self.aws_try(["ec2", "delete-volume", "--volume-id", v["VolumeId"]])
        if vols:
            self.emit("down " + self.name + ": orphaned PVC volumes deleted: " + str(len(vols)))

    def delete_state_bucket(self) -> None:
        bucket = self.state_bucket()
        if not self.has_bucket():
            self.emit("down " + self.name + ": state bucket already absent")
            return
        while True:  # versioned bucket: remove every version and delete marker, in batches of 1000
            data = self.aws_json(["s3api", "list-object-versions", "--bucket", bucket, "--max-items", "1000"], "list state versions")
            objs = [{"Key": o["Key"], "VersionId": o["VersionId"]} for o in data.get("Versions", []) + data.get("DeleteMarkers", [])]
            if not objs:
                break
            self.aws(["s3api", "delete-objects", "--bucket", bucket, "--delete", json.dumps({"Objects": objs, "Quiet": True})],
                     what="empty state bucket")
        self.aws(["s3api", "delete-bucket", "--bucket", bucket], what="delete state bucket")
        _log(logging.INFO, "down", "state bucket emptied and deleted", environment=self.name)
        self.emit("down " + self.name + ": state bucket deleted: " + bucket)

    def scan(self) -> List[str]:
        left = []
        for arn in self.tagged_arns():
            if ":kms:" in arn and ":key/" in arn:
                state = self.aws_try(["kms", "describe-key", "--key-id", arn])
                try:
                    if state is not None and json.loads(state.stdout)["KeyMetadata"]["KeyState"] == "PendingDeletion":
                        continue
                except (ValueError, KeyError):
                    pass
            left.append(arn)
        return left


def run_down(environment, account_id: str, confirm: Optional[str], env: Dict[str, str], repo_root: str, *,
             dry_run: bool = False, runner=access.default_runner, tf_destroy: Optional[Callable[[str], Any]] = None,
             emit: Callable[[str], None] = print, pause: Callable[[float], None] = time.sleep,
             redact: Callable[[str], str] = lambda s: s, **tunnel_kwargs) -> int:
    access.setup_logging()
    name = environment.name
    _log(logging.INFO, "down", "start", environment=name, dry_run=dry_run)
    if name not in SUPPORTED_ENVIRONMENTS:
        raise DownError("down supports only " + "/".join(SUPPORTED_ENVIRONMENTS) + " (dev is never torn down by the CLI)")
    if confirm is None and not dry_run:
        raise DownError("refusing to tear down " + name + " without --confirm <account id>; nothing was changed")
    t = Teardown(environment, account_id, env, repo_root, runner, emit, pause, redact)
    if confirm is not None:
        t.guard(confirm)
    else:  # dry run without --confirm: still prove which account the listing is about
        live = t.aws_json(["sts", "get-caller-identity"], "sts get-caller-identity").get("Account")
        if live != account_id:
            raise DownError("live AWS account differs from the declared account id; nothing was changed")
    if dry_run:
        for line in t.plan_lines():
            emit("PLAN down " + name + ": " + line)
        _log(logging.INFO, "down", "dry run complete; nothing changed", environment=name)
        return 0
    if tf_destroy is None:
        raise DownError("terraform destroy callable is required")
    started = time.monotonic()
    vpc = t.vpc_id()
    t.kubernetes(repo_root, **tunnel_kwargs)
    t.lift_protection(vpc)
    t.delete_final_snapshot()
    t.terraform(tf_destroy)
    t.delete_final_snapshot()  # the destroy just created it again; synthetic data only
    vpc = t.vpc_id()
    t.delete_load_balancers(vpc)
    t.delete_ecr()
    t.delete_secrets()
    t.delete_volumes()
    if vpc:
        t.delete_enis_and_sgs(vpc)
        t.delete_network(vpc)
    t.delete_state_bucket()
    left = t.scan()
    _log(logging.INFO, "down", "done", environment=name, leftovers=len(left), duration_ms=int((time.monotonic() - started) * 1000))
    if left:
        _log(logging.ERROR, "down", "tagged leftovers remain", environment=name, error_code="leftovers", count=len(left))
        for arn in left:
            emit("LEFTOVER " + arn)
        emit("down " + name + ": " + str(len(left)) + " tagged resource(s) remain (the tagging index can lag a few minutes; rerun `sumak down "
             + name + " --confirm <account id>`)")
        return 1
    emit("down " + name + ": complete; no tagged leftovers")
    return 0
