"""The REAL `sumak up` infra phase against a stateful fake of AWS + Terraform (SCRUM-299). No network."""
from __future__ import annotations

import argparse
import io
import json
import os
import sys
import tempfile
import unittest
from contextlib import redirect_stderr, redirect_stdout
from pathlib import Path
from unittest import mock

REPO_ROOT = Path(__file__).resolve().parents[1]
sys.dont_write_bytecode = True
sys.path.insert(0, str(REPO_ROOT / "scripts/sumak"))
import cli  # noqa: E402
import images  # noqa: E402
import n8n  # noqa: E402
import environments  # noqa: E402
import terraform as tf  # noqa: E402

QA = environments.ENVIRONMENTS["qa"]
ACCOUNT = "111122223333"
BUCKET = QA.state_bucket(ACCOUNT)
BUCKET_ADDRESS = "module.state_backend.awscc_s3_bucket.this"
POLICY_ADDRESS = "module.state_backend.aws_s3_bucket_policy.this"
OUTPUTS = {
    "network": {"vpc_id": {"value": "vpc-1"}, "subnet_ids_by_tier": {"value": {
        "public": {"a": "subnet-pub-a", "b": "subnet-pub-b"},
        "application": {"a": "subnet-a", "b": "subnet-b", "c": "subnet-c"}, "data": {"a": "subnet-d"}}}},
    "bastion": {"bastion_security_group_id": {"value": "sg-bastion"}},
}


DIGEST = "sha256:" + "c" * 64


def res(out="", rc=0, err=""):
    return cli.AwsResult(rc, out, err)


class Account:
    """One AWS account plus the Terraform state kept in its bucket."""

    def __init__(self, bucket=False, applied=(), managed=(), policy=None, changes=("create",)):
        self.bucket, self.policy = bucket, bucket if policy is None else policy
        self.applied, self.managed = set(applied), set(managed)
        self.changes = list(changes)
        self.log = []      # (kind, root or operation)
        self.writes = []   # everything that changes AWS or state
        self.env_by_root = {}
        self.parameters = {}  # SSM SecureStrings
        self.pushed = []      # image names pushed to ECR
        self.scans = {}
        self.argvs = []

    def __call__(self, argv, env, stdin=None):
        self.argvs.append(list(argv))
        if argv[0] == "aws":
            return self.aws(argv, stdin)
        if argv[0] == "terraform":
            return self.terraform(argv, env)
        return self.docker(argv)

    def docker(self, argv):
        if argv[0] == "trivy":
            self.scans[argv[-1].split("/")[1].split(":")[0]] = argv
        if argv[:3] == ["docker", "image", "inspect"]:
            return res("sha256:" + "d" * 64 + "\n")
        if argv[:2] == ["docker", "push"]:
            name = argv[2].split("/")[-1].split(":")[0]
            self.pushed.append(name)
            self.writes.append("push " + name)
            return res("x: digest: " + DIGEST + " size: 1\n")
        return res()

    def aws(self, argv, stdin=None):
        if "ssm" in argv:
            if "put-parameter" in argv:
                request = json.loads(stdin)
                self.parameters[request["Name"]] = request["Value"]
                self.writes.append("parameter " + request["Name"])
                return res()
            name = argv[argv.index("--name") + 1]
            return res(self.parameters[name] + "\n") if name in self.parameters else res(rc=254, err="ParameterNotFound")
        if "get-caller-identity" in argv:
            return res(json.dumps({"Account": ACCOUNT}))
        if "get-login-password" in argv:
            return res("ecr-password\n")
        if "describe-images" in argv:
            repository = argv[argv.index("--repository-name") + 1]
            return res() if repository.split("/")[-1] in self.pushed else res(rc=254, err="ImageNotFoundException")
        op, rest = " ".join(argv[7:9]), argv[9:]
        if op == "s3api head-bucket":
            return res(rc=0 if self.bucket else 254)
        if op == "s3api get-bucket-policy":
            return res("{}") if self.policy else res(rc=254, err="NoSuchBucketPolicy")
        if op == "s3api create-bucket":
            self.bucket = True
            self.writes.append(op)
            return res()
        if op.startswith("s3api put-"):
            self.policy = self.policy or op == "s3api put-bucket-policy"
            self.writes.append(op)
            return res()
        if op.startswith("s3 cp"):
            root = rest[0].split("/")[-2]
            if not self.bucket or root not in self.applied:
                return res(rc=1)
            return res(json.dumps({"outputs": OUTPUTS.get(root, {})}))
        if op == "iam list-roles":
            return res(json.dumps({"Roles": [{"RoleName": n, "Arn": "arn:x:" + n}
                                             for n in ("LabEksClusterRole", "LabEksNodeRole")]}))
        if op == "ec2 describe-subnets":
            ids = rest[rest.index("--subnet-ids") + 1:]
            return res(json.dumps({"Subnets": [{"SubnetId": i, "AvailabilityZone": "us-east-1" + i[-1]} for i in ids]}))
        if op == "ec2 describe-instances":
            return res(json.dumps({"Reservations": []}))
        if op == "eks describe-cluster":
            if "eks" not in self.applied:
                return res(rc=254)
            return res(json.dumps({"cluster": {"resourcesVpcConfig": {"clusterSecurityGroupId": "sg-eks"}}}))
        return res(rc=1, err="unexpected " + op)

    def terraform(self, argv, env):
        root = os.path.basename(argv[1].split("=", 1)[1])
        cmd, args = argv[2], argv[3:]
        self.log.append((cmd, root))
        self.env_by_root[root] = env
        if not self.bucket:
            return res(rc=1, err="Error: Failed to get existing workspaces: S3 bucket does not exist.")
        if cmd == "plan":
            self.env_by_root[root] = dict(env)
        if cmd == "init":
            return res()
        if cmd == "state":
            if root not in self.applied and not self.managed:
                return res(rc=1, err="No state file was found!")
            return res("\n".join(sorted(self.managed)) + "\n")
        if cmd == "import":
            address = args[-2]
            if address in self.managed:
                return res(rc=1, err="Error: Resource already managed by Terraform")
            self.managed.add(address)
            self.writes.append("import " + address)
            return res()
        if cmd == "plan":
            return res()
        if cmd == "show":
            return res(json.dumps({"resource_changes": [{"change": {"actions": self.changes}}]}))
        if cmd == "apply":
            if root == "state-backend":
                if BUCKET_ADDRESS not in self.managed:
                    return res(rc=1, err="Error: AlreadyExists: " + BUCKET)
                self.managed.add(POLICY_ADDRESS)
            self.applied.add(root)
            self.writes.append("apply " + root)
            return res()
        return res(rc=1, err="unexpected terraform " + cmd)

    def roots(self, cmd):
        return [root for c, root in self.log if c == cmd]


class Base(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.root = self.tmp.name
        self.creds = os.path.join(self.root, "credentials.env")
        with open(self.creds, "w") as fh:
            fh.write("SUMAK_QA_AWS_ACCOUNT_ID=" + ACCOUNT + "\nSUMAK_QA_AWS_ACCESS_KEY_ID=AKIAXXXX\n"
                     "SUMAK_QA_AWS_SECRET_ACCESS_KEY=s3cret\nSUMAK_QA_AWS_SESSION_TOKEN=tok\n")
        self.prompts = 0

    def write(self, root, name, text):
        directory = os.path.join(self.root, QA.account_dir_rel, root)
        os.makedirs(directory, exist_ok=True)
        path = os.path.join(directory, name)
        with open(path, "w") as fh:
            fh.write(text)
        return path

    def infra(self, account, confirmed=True, env=None, dry_run=False, telegram=True):
        if telegram:
            with open(self.creds) as fh:
                text = fh.read()
            if "TELEGRAM" not in text:
                with open(self.creds, "a") as fh:
                    fh.write("SUMAK_QA_TELEGRAM_BOT_TOKEN=123:synthetic-bot\nSUMAK_QA_TELEGRAM_CHAT_ID=-4242\n")
        def confirm(*_args):
            self.prompts += 1
            return confirmed
        options = argparse.Namespace(yes=False, from_phase=None, only="infra", dry_run=dry_run, rotate_admin=False)
        out = io.StringIO()
        with mock.patch.object(cli, "default_aws_runner", account), \
                mock.patch.object(cli, "_secret_runner", account), \
                mock.patch.object(cli, "IMAGES_RUNNER", account), \
                mock.patch.object(cli, "run_check", lambda *a, **k: 0), \
                mock.patch.object(cli, "_repo_root", lambda: self.root), \
                mock.patch.object(cli, "_git_commit", lambda: "abc"), \
                mock.patch.dict(os.environ, env or {}), \
                redirect_stdout(out), redirect_stderr(out):
            rc = cli._run_up("qa", self.creds, options, confirm=confirm)
        return rc, out.getvalue()


class FirstRunTest(Base):
    def test_empty_account_is_applied_root_by_root_after_one_confirmation(self):
        account = Account()
        rc, out = self.infra(account)
        self.assertEqual(rc, 0, out)
        self.assertEqual(self.prompts, 1)
        self.assertEqual(account.roots("apply"), list(QA.roots))
        sequence = [(c, r) for c, r in account.log if c in ("plan", "apply")]
        self.assertEqual(sequence, [(c, r) for r in QA.roots for c in ("plan", "apply")])
        self.assertEqual(account.env_by_root["postgresql"]["TF_VAR_admin_security_group_id"], "sg-bastion")

    def test_kept_roots_and_bucket_with_destroyed_compute(self):
        kept = ("state-backend", "network", "network-boundaries", "ecr", "ecr-platform")
        account = Account(bucket=True, applied=kept, managed=(BUCKET_ADDRESS, POLICY_ADDRESS))
        rc, out = self.infra(account)
        self.assertEqual(rc, 0, out)
        self.assertEqual(account.roots("apply"), list(QA.roots))
        self.assertEqual(account.roots("import"), [])

    def test_declined_confirmation_writes_nothing(self):
        account = Account()
        rc, _ = self.infra(account, confirmed=False)
        self.assertEqual(rc, 1)
        self.assertEqual(account.writes, [])

    def test_destroy_or_replace_is_still_refused(self):
        account = Account(bucket=True, managed=(BUCKET_ADDRESS, POLICY_ADDRESS), changes=("delete", "create"))
        rc, out = self.infra(account)
        self.assertEqual(rc, 1)
        self.assertIn("refusing to apply", out)
        self.assertEqual(account.roots("apply"), [])

    def test_dry_run_writes_nothing(self):
        account = Account()
        rc, out = self.infra(account, dry_run=True)
        self.assertEqual(rc, 0, out)
        self.assertEqual((account.writes, account.log, self.prompts), ([], [], 0))
        self.assertFalse(os.path.exists(os.path.join(self.root, ".sumak")))


class StateBucketAdoptionTest(Base):
    def test_bucket_and_policy_are_imported_once(self):
        account = Account()
        self.assertEqual(self.infra(account)[0], 0)
        imports = ["import " + BUCKET_ADDRESS, "import " + POLICY_ADDRESS]
        self.assertEqual([w for w in account.writes if w.startswith("import")], imports)
        self.assertEqual(self.infra(account)[0], 0)
        self.assertEqual([w for w in account.writes if w.startswith("import")], imports)

    def test_bucket_without_policy_imports_only_the_bucket(self):
        account = Account(bucket=True, policy=False)
        rc, out = self.infra(account)
        self.assertEqual(rc, 0, out)
        self.assertEqual([w for w in account.writes if w.startswith("import")], ["import " + BUCKET_ADDRESS])

    def test_unreadable_state_stops_before_import(self):
        account = Account(bucket=True)
        original = account.terraform
        account.terraform = lambda argv, env: res(rc=1, err="AccessDenied") if argv[2] == "state" else original(argv, env)
        rc, out = self.infra(account)
        self.assertEqual(rc, 1)
        self.assertEqual(account.writes, [])
        self.assertIn("terraform state list failed", out)


class TfvarsOverrideTest(Base):
    def test_files_overriding_derived_variables_are_refused_before_confirmation(self):
        first = self.write("postgresql", "qa.auto.tfvars", 'vpc_id = "vpc-old"\nprivate_data_subnet_ids = [\n  "s",\n]\n')
        second = self.write("eks", "ci.auto.tfvars.json", json.dumps({"node_role_arn": "arn:old"}))
        third = self.write("network", "terraform.tfvars", 'account_id="999999999999"\n')
        account = Account()
        rc, out = self.infra(account)
        self.assertEqual(rc, 1)
        for path, name in ((first, "vpc_id"), (second, "node_role_arn"), (third, "account_id")):
            self.assertIn(os.path.relpath(path, self.root), out)
            self.assertIn(name, out)
            self.assertTrue(os.path.exists(path))  # never moved or deleted
        self.assertEqual((self.prompts, account.writes), (0, []))

    def test_operator_variables_comments_and_nested_keys_are_allowed(self):
        self.write("alb", "operator.auto.tfvars",
                   'certificate_arn = "arn:aws:acm:x"\noperator_ingress_cidrs = ["203.0.113.1/32"] # vpc_id = 1\n'
                   '# account_id = "1"\n/* vpc_id = "x" */\n')
        self.write("eks", "extra.auto.tfvars", 'root_volume_size = 40\nlabels = {\n  node_role_arn = "n"\n}\n')
        account = Account()
        rc, out = self.infra(account)
        self.assertEqual(rc, 0, out)

    def test_certificate_arn_is_refused_only_when_the_cli_supplies_it(self):
        path = self.write("alb", "operator.auto.tfvars", 'certificate_arn = "arn:aws:acm:old"\n')
        rc, out = self.infra(Account(), env={"SUMAK_QA_CERTIFICATE_ARN": "arn:aws:acm:new"})
        self.assertEqual(rc, 1)
        self.assertIn(os.path.relpath(path, self.root), out)

    def test_plain_apply_refuses_too(self):
        self.write("bastion", "x.auto.tfvars", "existing_running_ec2_count = 0\n")
        account = Account()
        with self.assertRaises(tf.TerraformError) as raised:
            tf.run_terraform("apply", "qa", account_id=ACCOUNT, env={}, runner=account, emit=lambda m: None,
                             repo_root=self.root, confirm=ACCOUNT)
        self.assertIn("x.auto.tfvars", str(raised.exception))
        self.assertEqual(account.writes, [])

    def test_derived_variable_list_matches_what_is_wired(self):
        account = Account(bucket=True, applied=QA.roots)
        ctx = tf.build_ctx("qa", ACCOUNT, {"SUMAK_QA_CERTIFICATE_ARN": "arn:c"}, runner=account, repo_root=self.root)
        for root in QA.roots:
            wired = {key[len("TF_VAR_"):] for key in tf.wire_vars(ctx, root)}
            self.assertEqual(wired | {"account_id"}, tf.derived_vars(QA, root, ctx.env_base), root)


class N8nBeforeItsRootTest(Base):
    """SCRUM-300: parameters and images exist before the n8n root boots its host."""

    def test_parameters_and_images_are_ready_before_the_n8n_apply(self):
        account = Account()
        rc, out = self.infra(account)
        self.assertEqual(rc, 0, out)
        self.assertEqual(sorted(account.parameters), sorted("/sumak/qa/n8n/" + k for k in (
            "postgres-password", "encryption-key", "webhook-credential", "webhook-hmac-key", "telegram-bot-token",
            "telegram-test-chat-id", "telegram-link-credential", "telegram-link-hmac-key")))
        self.assertEqual(sorted(account.pushed), sorted(n8n.IMAGE_NAMES))
        apply_n8n = account.writes.index("apply n8n")
        self.assertTrue(all(account.writes.index(w) < apply_n8n for w in account.writes
                            if w.startswith(("push ", "parameter "))))
        self.assertGreater(account.writes.index("push n8n"), account.writes.index("apply ecr-platform"))
        self.assertEqual(json.loads(account.env_by_root["n8n"]["TF_VAR_n8n_image_digests"]),
                         {name: DIGEST for name in n8n.IMAGE_NAMES})
        self.assertIn("--pkg-types", account.scans["n8n"])  # ADR-0020
        self.assertNotIn("--pkg-types", account.scans["n8n-nginx"])
        flat = " ".join(a for argv in account.argvs for a in argv)
        for secret in ["123:synthetic-bot", "-4242", *account.parameters.values()]:
            self.assertNotIn(secret, flat)
            self.assertNotIn(secret, out)

    def test_rerun_keeps_generated_values_and_does_not_rebuild(self):
        account = Account()
        self.assertEqual(self.infra(account)[0], 0)
        before, pushes = dict(account.parameters), list(account.pushed)
        rc, out = self.infra(account)
        self.assertEqual(rc, 0, out)
        self.assertEqual((account.parameters, account.pushed), (before, pushes))

    def test_missing_telegram_values_stop_before_any_apply(self):
        account = Account()
        rc, out = self.infra(account, telegram=False)
        self.assertEqual(rc, 1)
        self.assertIn("SUMAK_QA_TELEGRAM_BOT_TOKEN=<value>, SUMAK_QA_TELEGRAM_CHAT_ID=<value>", out)
        self.assertEqual(account.writes, [])

    def test_stored_telegram_values_are_enough(self):
        account = Account()
        account.parameters = {"/sumak/qa/n8n/telegram-bot-token": "stored", "/sumak/qa/n8n/telegram-test-chat-id": "7"}
        rc, out = self.infra(account, telegram=False)
        self.assertEqual(rc, 0, out)
        self.assertEqual(account.parameters["/sumak/qa/n8n/telegram-bot-token"], "stored")

    def test_host_goes_in_the_environment_vpc_public_subnet(self):
        account = Account()
        rc, out = self.infra(account)
        self.assertEqual(rc, 0, out)
        wired = account.env_by_root["n8n"]
        self.assertEqual((wired["TF_VAR_vpc_id"], wired["TF_VAR_subnet_id"]), ("vpc-1", "subnet-pub-a"))

    def test_plain_apply_names_the_images_command_instead_of_booting_the_host(self):
        account = Account()
        self.infra(account, dry_run=True)  # writes credentials only
        options = argparse.Namespace(confirm=ACCOUNT, allow_destroy=False)
        out = io.StringIO()
        with mock.patch.object(cli, "default_aws_runner", account), mock.patch.object(cli, "_secret_runner", account), \
                mock.patch.object(cli, "run_check", lambda *a, **k: 0), \
                mock.patch.object(cli, "_repo_root", lambda: self.root), redirect_stdout(out), redirect_stderr(out):
            rc = cli._run_terraform("apply", "qa", self.creds, options)
        self.assertEqual(rc, 1)
        self.assertIn("./sumak images qa --only n8n,n8n-postgres,n8n-nginx", out.getvalue())
        self.assertNotIn("apply n8n", account.writes)


if __name__ == "__main__":
    unittest.main()
