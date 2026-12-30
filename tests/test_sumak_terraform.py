"""Unit tests for scripts/sumak/terraform.py (SCRUM-179 part B). No network, fake runner."""
from __future__ import annotations

import importlib.util, json, os, sys, tempfile, unittest
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parents[1]
sys.dont_write_bytecode = True
SPEC = importlib.util.spec_from_file_location("sumak_terraform", REPO_ROOT / "scripts/sumak/terraform.py")
tf = importlib.util.module_from_spec(SPEC); sys.modules[SPEC.name] = tf; SPEC.loader.exec_module(tf)

DEV, INTEGRATION = "111111111111", "222222222222"
BUCKET = "sumak-dev-tfstate-" + DEV + "-us-east-1"
NET = {"vpc_id": {"value": "vpc-123"}, "subnet_ids_by_tier": {"value": {
    "application": {"a": "subnet-app-a", "b": "subnet-app-b", "c": "subnet-app-c"},
    "data": {"a": "subnet-data-a", "b": "subnet-data-b"}, "public": {"a": "subnet-pub-a"}}}}
AZS = {"subnet-app-a": "us-east-1a", "subnet-app-b": "us-east-1b", "subnet-app-c": "us-east-1c"}
ORDER = ("state-backend", "network", "network-boundaries", "ecr", "ecr-platform", "bastion", "eks", "admin-access", "postgresql")

def ok(out="", rc=0):
    return tf.CommandResult(rc, out, "")

class Fake:
    def __init__(self, bucket=True, applied=(), changes=None, integ_bucket=None):
        self.calls, self.bucket, self.applied = [], bucket, set(applied)
        self.integ_bucket = bucket if integ_bucket is None else integ_bucket
        self.changes, self.created = changes or [{"change": {"actions": ["create"]}}], []

    def __call__(self, argv, env):
        self.calls.append((list(argv), dict(env)))
        return self._aws(argv) if argv[0] == "aws" else self._tf(argv)

    def _aws(self, a):
        op, rest = " ".join(a[7:9]), a[9:]
        if op.startswith("s3api head-bucket"):
            b = rest[rest.index("--bucket") + 1]
            return ok(rc=0 if (self.integ_bucket if "integration" in b else self.bucket) else 1)
        if op.startswith("s3api create-bucket"):
            self.created.append(rest[rest.index("--bucket") + 1]); return ok()
        if op.startswith("s3api"):
            return ok()
        if op.startswith("s3 cp"):
            parts = (rest[0].split("/", 3)[3] if rest and rest[0].count("/") >= 3 else "").split("/")
            root = parts[2] if len(parts) > 2 else ""
            outputs = {"network": NET, "eks": {}, "bastion": {"bastion_security_group_id": {"value": "sg-bastion"}}}.get(root, {})
            return ok(json.dumps({"outputs": outputs})) if root in self.applied else ok(rc=1)
        if op.startswith("iam list-roles"):
            roles = [{"RoleName": "LabEksClusterRole", "Arn": "arn:x:LabEksClusterRole"}, {"RoleName": "LabEksNodeRole", "Arn": "arn:x:LabEksNodeRole"}]
            return ok(json.dumps({"Roles": roles}))
        if op.startswith("ec2 describe-subnets"):
            ids = rest[rest.index("--subnet-ids") + 1:]
            return ok(json.dumps({"Subnets": [{"SubnetId": i, "AvailabilityZone": AZS.get(i, "us-east-1a")} for i in ids]}))
        if op.startswith("ec2 describe-instances"):
            insts = [{"InstanceId": "i-x", "InstanceType": "t3.micro", "State": {"Name": "running"}, "CpuOptions": {"CoreCount": 2, "ThreadsPerCore": 1}},
                     {"InstanceId": "i-b", "InstanceType": "t3.micro", "State": {"Name": "running"}, "CpuOptions": {"CoreCount": 2, "ThreadsPerCore": 1}, "Tags": [{"Key": "Name", "Value": tf.BASTION_NAME_TAG}]}]
            return ok(json.dumps({"Reservations": [{"Instances": insts}]}))
        if op.startswith("eks describe-cluster"):
            return ok(json.dumps({"cluster": {"resourcesVpcConfig": {"clusterSecurityGroupId": "sg-eks"}}}))
        return ok(rc=1)

    def _tf(self, a):
        cmd = next((x for x in a[1:] if not x.startswith("-")), "")
        if cmd in ("init", "apply"):
            return ok()
        if cmd == "state":  # the state bucket is already imported (adoption is covered in test_sumak_up_infra)
            return ok(tf.STATE_BUCKET_ADDRESS + "\n" + tf.STATE_POLICY_ADDRESS + "\n")
        if cmd == "plan":
            return ok(rc=self.plan_rc if any("-detailed-exitcode" in x for x in a) else 0)
        if cmd == "show":
            return ok(json.dumps({"resource_changes": self.changes}))
        return ok(rc=1)

    plan_rc = 2

def run(command, runner, tmp, **kw):
    out = []
    rc = tf.run_terraform(command, "dev", dev_account_id=DEV, integration_account_id=INTEGRATION, env={"PATH": "/usr/bin"},
                          runner=runner, emit=out.append, repo_root=tmp, secrets=["topsecret"], **kw)
    return rc, out, runner.calls

def applied(c):
    return c[0][0] == "terraform" and "apply" in c[0] and c[0][-1].endswith(".tfplan")

QA, PROD = "333333333333", "444444444444"
ACCOUNTS = {"qa": QA, "prod": PROD}

CERT = "arn:aws:acm:us-east-1:000000000000:certificate/test"

def run_env(command, environment, runner, tmp, extra_env=None, **kw):
    out = []
    base = {"PATH": "/usr/bin", "SUMAK_" + environment.upper() + "_CERTIFICATE_ARN": CERT}
    base.update(extra_env or {})
    rc = tf.run_terraform(command, environment, account_id=ACCOUNTS[environment], env=base,
                          runner=runner, emit=out.append, repo_root=tmp, secrets=["topsecret"], **kw)
    return rc, out, runner.calls

class PerEnv(unittest.TestCase):
    def test_qa_prod_plan_resolve_own_dir_bucket_profile_and_no_integration(self):
        for env, profile, prefix in (("qa", "sumak-qa", "sumak-qa"), ("prod", "sumak-prod-core", "sumak-prod")):
            with self.subTest(env=env):
                with tempfile.TemporaryDirectory() as tmp:
                    rc, out, calls = run_env("plan", env, Fake(applied=list(ORDER)), tmp)
                self.assertEqual(rc, 0)
                bucket = prefix + "-tfstate-" + ACCOUNTS[env] + "-us-east-1"
                tfc = [(a, e) for a, e in calls if a[0] == "terraform"]
                account_dir = os.path.join("infra", "accounts", profile, "us-east-1", env)
                self.assertTrue(all(account_dir in a[1] for a, _ in tfc))
                self.assertTrue(all("-backend-config=bucket=" + bucket in a for a, _ in tfc if "init" in a))
                self.assertTrue(all("TF_VAR_integration_account_id" not in e and e["TF_VAR_account_id"] == ACCOUNTS[env] for _, e in tfc))
                self.assertTrue(all(os.path.join(".sumak", "tf", ACCOUNTS[env]) in e["TF_DATA_DIR"] for _, e in tfc))
                aws = [a for a, _ in calls if a[0] == "aws"]
                self.assertEqual({a[2] for a in aws}, {profile})
                self.assertTrue(any(("s3://" + bucket + "/us-east-1/" + env + "/network/terraform.tfstate") in " ".join(a) for a in aws))
                self.assertIn("sumak plan " + env + ": region", out[0])

    def test_dev_still_gets_integration_var(self):
        with tempfile.TemporaryDirectory() as tmp:
            r = Fake(applied=list(ORDER)); run("plan", r, tmp)
        envs = [e for a, e in r.calls if a[0] == "terraform"]
        self.assertTrue(all(e["TF_VAR_integration_account_id"] == INTEGRATION for e in envs))

    def test_bastion_and_cluster_lookups_use_environment_names(self):
        for env, cluster in (("qa", "sumak-qa"), ("prod", "sumak-prod")):
            with self.subTest(env=env):
                with tempfile.TemporaryDirectory() as tmp:
                    r = Fake(applied=list(ORDER))
                    orig = r._aws
                    def aws(a, orig=orig, env=env):
                        if a[7:9] == ["ec2", "describe-instances"]:
                            tag = "sumak-" + env + "-bastion"
                            insts = [{"InstanceId": "i-b", "InstanceType": "t3.micro", "State": {"Name": "running"}, "CpuOptions": {"CoreCount": 2, "ThreadsPerCore": 1}, "Tags": [{"Key": "Name", "Value": tag}]}]
                            return ok(json.dumps({"Reservations": [{"Instances": insts}]}))
                        return orig(a)
                    r._aws = aws
                    run_env("plan", env, r, tmp)
                envs = {a[1].split("chdir=")[-1]: e for a, e in r.calls if a[0] == "terraform"}
                b = next(v for k, v in envs.items() if k.endswith("/bastion"))
                self.assertEqual(b["TF_VAR_existing_running_ec2_count"], "0")  # own bastion excluded
                self.assertTrue(any(a[0] == "aws" and "describe-cluster" in a and cluster in a for a, _ in r.calls))

    def test_apply_confirm_must_match_that_environments_account(self):
        for env, other in (("qa", PROD), ("prod", QA), ("qa", DEV)):
            with self.subTest(env=env, other=other):
                with tempfile.TemporaryDirectory() as tmp:
                    r = Fake(applied=list(ORDER))
                    with self.assertRaises(tf.TerraformError) as ctx:
                        run_env("apply", env, r, tmp, confirm=other)
                self.assertIn(env, str(ctx.exception))
                self.assertEqual(r.created, [])
                self.assertEqual([c for c in r.calls if applied(c)], [])

    def test_apply_creates_only_own_bucket_and_refuses_destroy(self):
        for env, prefix in (("qa", "sumak-qa"), ("prod", "sumak-prod")):
            with self.subTest(env=env):
                with tempfile.TemporaryDirectory() as tmp:
                    r = Fake(applied=list(ORDER), bucket=False)
                    rc, out, calls = run_env("apply", env, r, tmp, confirm=ACCOUNTS[env])
                self.assertEqual(rc, 0)
                self.assertEqual(r.created, [prefix + "-tfstate-" + ACCOUNTS[env] + "-us-east-1"])
                self.assertEqual(len([c for c in calls if applied(c)]), len(tf.envs.get_environment(env).roots))
                with tempfile.TemporaryDirectory() as tmp:
                    r = Fake(applied=list(ORDER), changes=[{"change": {"actions": ["delete", "create"]}}])
                    rc, out, calls = run_env("apply", env, r, tmp, confirm=ACCOUNTS[env])
                self.assertEqual((rc, [c for c in calls if applied(c)]), (1, []))

    def test_unknown_environment_refused_listing_supported(self):
        with tempfile.TemporaryDirectory() as tmp:
            with self.assertRaises(tf.TerraformError) as ctx:
                tf.run_terraform("plan", "staging", account_id=QA, env={}, runner=Fake(), emit=lambda m: None, repo_root=tmp)
        for name in ("dev", "qa", "prod"):
            self.assertIn(name, str(ctx.exception))

    def test_dev_account_id_alias_and_roots_exist_per_environment(self):
        for env in tf.envs.ENVIRONMENTS.values():
            for root in env.roots:
                self.assertTrue((REPO_ROOT / env.account_dir_rel / root).is_dir(), env.name + "/" + root)
            self.assertTrue(set(env.roots).isdisjoint(env.excluded_roots))
            for root in env.roots:  # state key in each versions.tf matches the pattern
                text = (REPO_ROOT / env.account_dir_rel / root / "versions.tf").read_text(encoding="utf-8")
                self.assertIn('"' + env.state_key_for(root) + '"', text)

class QaProdRoots(unittest.TestCase):
    """SCRUM-285: every QA/PROD root plans with zero manual variables."""
    EXPECT = {"qa": ORDER + ("alb", "n8n"), "prod": ORDER + ("alb", "n8n")}

    def tf_envs(self, env, runner):
        return {a[1].split("chdir=")[-1].rsplit("/", 1)[-1]: e for a, e in runner.calls if a[0] == "terraform"}

    def test_roots_order_and_exclusions_per_environment(self):
        for env, roots in self.EXPECT.items():
            self.assertEqual(tf.envs.get_environment(env).roots, roots)
            for r in roots:
                self.assertTrue((REPO_ROOT / tf.envs.get_environment(env).account_dir_rel / r).is_dir(), env + "/" + r)
        self.assertEqual(tf.envs.get_environment("qa").excluded_roots, ("n8n-connectivity",))
        self.assertEqual(tf.envs.get_environment("prod").excluded_roots, ("n8n-connectivity",))

    def test_variables_derived_for_qa_and_prod_without_files(self):
        for env in ("qa", "prod"):
            with self.subTest(env=env), tempfile.TemporaryDirectory() as tmp:
                r = Fake(applied=list(ORDER) + ["network-boundaries"])
                rc, out, _ = run_env("plan", env, r, tmp)
                self.assertEqual(rc, 0, out)
                e = self.tf_envs(env, r)
                self.assertEqual(list(dict.fromkeys(k for k in e)), list(self.EXPECT[env]))
                self.assertEqual(e["eks"]["TF_VAR_cluster_role_arn"], "arn:x:LabEksClusterRole")
                self.assertEqual(json.loads(e["eks"]["TF_VAR_private_subnet_ids"]), ["subnet-app-a", "subnet-app-b", "subnet-app-c"])
                self.assertEqual(e["postgresql"]["TF_VAR_admin_security_group_id"], "sg-bastion")
                self.assertEqual(e["bastion"]["TF_VAR_existing_running_ec2_count"], "2")  # fake bastion carries the dev tag
                self.assertEqual(e["alb"]["TF_VAR_certificate_arn"], CERT)
                self.assertEqual(e["network"]["TF_VAR_account_id"], ACCOUNTS[env])
                created = [os.path.join(d, f) for d, _, fs in os.walk(tmp) for f in fs]
                self.assertFalse([f for f in created if f.endswith((".tfvars", ".tfvars.json"))], created)
                self.assertFalse(any(CERT in line for line in out))
                self.assertFalse(any("TF_VAR" in " ".join(a) for a, _ in r.calls))  # env only, never argv

    def test_alb_without_certificate_uses_self_signed_path(self):
        for env in ("qa", "prod"):
            with self.subTest(env=env), tempfile.TemporaryDirectory() as tmp:
                r = Fake(applied=list(ORDER) + ["network-boundaries"])
                out = []
                with self.assertLogs(tf.LOG, level="INFO") as logs:
                    rc = tf.run_terraform("plan", env, account_id=ACCOUNTS[env], env={"PATH": "/usr/bin"}, runner=r, emit=out.append, repo_root=tmp)
                self.assertEqual(rc, 0, out)
                self.assertNotIn("TF_VAR_certificate_arn", self.tf_envs(env, r)["alb"])
                self.assertTrue(any("self_signed" in line for line in logs.output), logs.output)
                self.assertNotIn("variable 'certificate_arn'", "\n".join(out))

    def test_qa_origin_host_is_added_to_certificate_sans_only_for_qa(self):
        origin = "https://qa.44-193-254-190.sslip.io"
        for env, expected in (("qa", ["qa.44-193-254-190.sslip.io"]), ("prod", None)):
            with self.subTest(env=env), tempfile.TemporaryDirectory() as tmp:
                r = Fake(applied=list(ORDER) + ["network-boundaries"])
                rc, out, _ = run_env("plan", env, r, tmp, extra_env={"SUMAK_QA_WEB_ORIGIN": origin})
                self.assertEqual(rc, 0, out)
                value = self.tf_envs(env, r)["alb"].get("TF_VAR_additional_dns_names")
                self.assertEqual(json.loads(value) if value else None, expected)

    def test_unset_or_invalid_qa_origin_passes_nothing(self):
        for origin in (None, "http://qa.x.sslip.io", "https://evil.example.com", "https://qa.x.sslip.io/path"):
            with self.subTest(origin=origin), tempfile.TemporaryDirectory() as tmp:
                r = Fake(applied=list(ORDER) + ["network-boundaries"])
                rc, out, _ = run_env("plan", "qa", r, tmp, extra_env={"SUMAK_QA_WEB_ORIGIN": origin} if origin else None)
                self.assertEqual(rc, 0, out)
                self.assertNotIn("TF_VAR_additional_dns_names", self.tf_envs("qa", r)["alb"])

    def test_missing_remote_state_blocks_named_root(self):
        with tempfile.TemporaryDirectory() as tmp:
            rc, out, _ = run_env("plan", "qa", Fake(applied=[r for r in ORDER if r != "network-boundaries"]), tmp)  # state absent
        text = "\n".join(out)
        self.assertEqual(rc, 1)
        self.assertIn("ROOT alb: blocked", text)
        self.assertIn("network-boundaries", text)

    def test_lookup_failure_names_root_and_variables(self):
        class NoRoles(Fake):
            def _aws(self, a):
                return ok(rc=1) if " ".join(a[7:9]).startswith("iam list-roles") else super()._aws(a)
        with tempfile.TemporaryDirectory() as tmp:
            rc, out, _ = run_env("plan", "prod", NoRoles(applied=list(ORDER)), tmp)
        text = "\n".join(out)
        self.assertIn("ROOT eks: error - root 'eks', variable(s) cluster_role_arn", text)

    def test_destroy_guard_and_confirmation_hold_for_qa_prod(self):
        for env in ("qa", "prod"):
            with self.subTest(env=env), tempfile.TemporaryDirectory() as tmp:
                r = Fake(applied=list(ORDER) + ["network-boundaries"], changes=[{"change": {"actions": ["delete"]}}])
                rc, out, calls = run_env("apply", env, r, tmp, confirm=ACCOUNTS[env])
                self.assertEqual(rc, 1)
                self.assertIn("--allow-destroy", "\n".join(out))
                self.assertFalse(any(applied(c) for c in calls))
                with self.assertRaises(tf.TerraformError):
                    run_env("apply", env, Fake(), tmp, confirm="999", interactive=False)

class T(unittest.TestCase):
    def test_order_and_exclusions(self):
        self.assertEqual(tf.ROOTS, ORDER)  # core roots; QA/PROD extend them (see PerEntry)
        for x in ("n8n", "n8n-connectivity", "alb"):
            self.assertIn(x, tf.EXCLUDED_ROOTS); self.assertNotIn(x, tf.ROOTS)

    def test_plan_never_writes_and_flags(self):
        with tempfile.TemporaryDirectory() as tmp:
            rc, out, calls = run("plan", Fake(applied=list(ORDER)), tmp)
        self.assertEqual(rc, 0)
        flat = [" ".join(c[0]) for c in calls]
        self.assertFalse(any(c[0][0] == "terraform" and "apply" in c[0] for c in calls))
        self.assertFalse(any("create-bucket" in a or "put-bucket" in a or "put-public" in a for a in flat))
        plans = [a for a in flat if a.startswith("terraform") and " plan " in " " + a + " "]; inits = [a for a in flat if " init " in " " + a + " "]
        self.assertTrue(all("-lock=false" in a and "-detailed-exitcode" in a for a in plans))
        self.assertTrue(inits and all("-reconfigure" in a and "-lockfile=readonly" in a and "-backend-config=bucket=" + BUCKET in a for a in inits))
        self.assertFalse(any("auto.tfvars" in a for a in flat))
        self.assertFalse(any("topsecret" in line for line in out))
        self.assertTrue(any(line.startswith("summary:") for line in out))

    def test_plan_missing_bucket_stops(self):
        with tempfile.TemporaryDirectory() as tmp:
            r = Fake(bucket=False)
            with self.assertRaises(tf.TerraformError):
                run("plan", r, tmp)
        self.assertFalse(any("create-bucket" in " ".join(c[0]) for c in r.calls))

    def test_blocked_not_success(self):
        with tempfile.TemporaryDirectory() as tmp:
            rc, out, _ = run("plan", Fake(applied=[]), tmp)
        self.assertNotEqual(rc, 0); text = "\n".join(out)
        for root in ("network-boundaries", "eks", "postgresql", "admin-access"): self.assertIn(root + ": blocked", text)

    def test_wiring_and_tf_data_dir(self):
        with tempfile.TemporaryDirectory() as tmp:
            r = Fake(applied=list(ORDER)); run("plan", r, tmp)
        envs = {a[1].split("chdir=")[-1]: e for a, e in r.calls if a[0] == "terraform"}
        eks = next(v for k, v in envs.items() if k.endswith("/eks")); pg = next(v for k, v in envs.items() if k.endswith("/postgresql"))
        self.assertEqual((eks["TF_VAR_cluster_role_arn"], eks["TF_VAR_node_role_arn"]), ("arn:x:LabEksClusterRole", "arn:x:LabEksNodeRole"))
        self.assertEqual(json.loads(eks["TF_VAR_private_subnet_ids"]), ["subnet-app-a", "subnet-app-b", "subnet-app-c"])
        self.assertEqual(json.loads(eks["TF_VAR_availability_zones"]), ["us-east-1a", "us-east-1b", "us-east-1c"])
        self.assertEqual((eks["TF_VAR_account_id"], eks["TF_VAR_integration_account_id"]), (DEV, INTEGRATION))
        self.assertEqual((pg["TF_VAR_vpc_id"], json.loads(pg["TF_VAR_private_data_subnet_ids"])), ("vpc-123", ["subnet-data-a", "subnet-data-b"]))
        self.assertEqual((pg["TF_VAR_identity_service_security_group_id"], pg["TF_VAR_config_service_security_group_id"]), ("sg-eks", "sg-eks"))
        self.assertEqual(pg["TF_VAR_admin_security_group_id"], "sg-bastion")
        b = next(v for k, v in envs.items() if k.endswith("/bastion"))
        self.assertEqual((b["TF_VAR_existing_running_ec2_count"], b["TF_VAR_existing_running_vcpu_count"]), ("1", "2"))  # excludes itself
        for v in envs.values():
            self.assertIn(os.path.join(".sumak", "tf", DEV), v["TF_DATA_DIR"]); self.assertIn(".sumak", v["TF_PLUGIN_CACHE_DIR"])

    def test_apply_confirmation(self):
        with tempfile.TemporaryDirectory() as tmp:
            with self.assertRaises(tf.TerraformError): run("apply", Fake(applied=list(ORDER)), tmp, interactive=False)  # non-tty no flag
        with tempfile.TemporaryDirectory() as tmp:
            r = Fake(applied=list(ORDER))
            with self.assertRaises(tf.TerraformError): run("apply", r, tmp, confirm="999999999999")  # wrong id
        self.assertEqual(r.created, [])

    def test_apply_creates_both_buckets_and_applies_saved_plans(self):
        with tempfile.TemporaryDirectory() as tmp:
            r = Fake(applied=list(ORDER), bucket=False); rc, out, calls = run("apply", r, tmp, confirm=DEV)
        self.assertEqual(rc, 0); self.assertIn(BUCKET, r.created)
        self.assertIn("sumak-dev-integration-tfstate-" + INTEGRATION + "-us-east-1", r.created)
        puts = " ".join(" ".join(c[0]) for c in calls)
        for need in ("put-bucket-versioning", "put-bucket-encryption", "put-public-access-block", "put-bucket-ownership-controls", "put-bucket-policy", "DenyInsecureTransport", "AES256", "BucketOwnerEnforced"):
            self.assertIn(need, puts)
        ap = [c for c in calls if applied(c)]
        self.assertEqual(len(ap), len(ORDER)); self.assertTrue(all(".sumak" in c[0][-1] for c in ap))
        self.assertTrue(any("-out=" in " ".join(c[0]) for c in calls))

    def test_apply_refuses_destroy_unless_allow_destroy(self):
        for actions, allow, want_rc in [(["delete", "create"], False, 1), (["delete"], False, 1), (["delete", "create"], True, 0)]:
            with tempfile.TemporaryDirectory() as tmp:
                r = Fake(applied=list(ORDER), changes=[{"change": {"actions": actions}}]); rc, out, calls = run("apply", r, tmp, confirm=DEV, allow_destroy=allow)
                self.assertEqual(rc, want_rc)
                if not allow: self.assertEqual([c for c in calls if applied(c)], []); self.assertTrue(any("allow-destroy" in line for line in out))

    def test_apply_stops_at_first_failure(self):
        with tempfile.TemporaryDirectory() as tmp:
            r = Fake(applied=list(ORDER), changes=[]); orig = r._tf
            r._tf = lambda a: ok(rc=1) if next((x for x in a[1:] if not x.startswith("-")), "") == "apply" else orig(a)
            rc, out, calls = run("apply", r, tmp, confirm=DEV)
        self.assertEqual((rc, len([c for c in calls if applied(c)])), (1, 1))

if __name__ == "__main__":
    unittest.main()
