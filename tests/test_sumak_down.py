"""Unit tests for scripts/sumak/down.py (SCRUM-293). Every aws/kubectl/terraform call is mocked; nothing touches AWS."""
from __future__ import annotations

import io
import json
import sys
import tempfile
import unittest
from contextlib import redirect_stderr, redirect_stdout
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parents[1]
sys.dont_write_bytecode = True
sys.path.insert(0, str(REPO_ROOT / "scripts/sumak"))
sys.path.insert(0, str(REPO_ROOT / "tests"))
import access  # noqa: E402
import cli  # noqa: E402
import down  # noqa: E402
import environments  # noqa: E402
from test_sumak_access import FakePopen  # noqa: E402

QA = environments.ENVIRONMENTS["qa"]
PROD = environments.ENVIRONMENTS["prod"]
DEV = environments.ENVIRONMENTS["dev"]
QA_ID = "183172833766"
TUNNEL = dict(popen=FakePopen(), port_factory=lambda: 45000, probe=lambda p: True, sleep=lambda s: None)


def ok(obj=None):
    return access.Result(0, json.dumps(obj if obj is not None else {}), "")


class FakeAws:
    """Records every call; answers describe/list calls with a small QA-like inventory."""

    def __init__(self, live=QA_ID, leftovers_after=(), cluster=True):
        self.calls, self.live, self.cluster = [], live, cluster
        self.leftovers_after, self.deleted_vpc = list(leftovers_after), False
        self.enis = [{"NetworkInterfaceId": "eni-1", "Status": "available"}]

    def joined(self):
        return [" ".join(a) for a, _e, _s in self.calls]

    def __call__(self, argv, env, stdin=None):
        self.calls.append((list(argv), dict(env), stdin))
        a = " ".join(argv)
        if argv[0] == "kubectl":
            if argv[1] == "get":
                return ok({"items": [{"metadata": {"namespace": "edge", "name": "gw"}, "spec": {"type": "LoadBalancer"}},
                                     {"metadata": {"namespace": "x", "name": "db"}, "spec": {"type": "ClusterIP"}}]})
            return access.Result(0, "", "")
        if "sts get-caller-identity" in a:
            return ok({"Account": self.live})
        if "resourcegroupstaggingapi" in a:
            return ok({"ResourceTagMappingList": [{"ResourceARN": x} for x in (self.leftovers_after if self.deleted_vpc else ["arn:aws:ec2:a:b:vpc/vpc-1"])]})
        if "describe-vpcs" in a:
            return ok({"Vpcs": [] if self.deleted_vpc else [{"VpcId": "vpc-1"}]})
        if "describe-repositories" in a:
            return ok({"repositories": [{"repositoryName": "sumak/qa/identity-svc"}, {"repositoryName": "sumak/prod/x"}]})
        if "list-secrets" in a:
            return ok({"SecretList": [{"Name": "sumak/qa/admin-bootstrap"}]})
        if "describe-load-balancers" in a:
            return ok({"LoadBalancers": [{"LoadBalancerArn": "arn:lb", "VpcId": "vpc-1"}]})
        if "describe-cluster" in a:
            if not self.cluster:
                return access.Result(254, "", "ResourceNotFoundException")
            return ok({"cluster": {"endpoint": "https://ABC.eks.amazonaws.com", "certificateAuthority": {"data": "Q0E="}}})
        if "describe-instances" in a:
            return ok({"Reservations": [{"Instances": [{"InstanceId": "i-0abc"}]}]})
        if "describe-db-instances" in a:
            return ok({"DBInstances": [{"Endpoint": {"Address": "db.local", "Port": 5432}}]})
        if "describe-network-interfaces" in a:
            enis, self.enis = self.enis, []
            return ok({"NetworkInterfaces": enis})
        if "describe-security-groups" in a:
            return ok({"SecurityGroups": [{"GroupId": "sg-d", "GroupName": "default"},
                                          {"GroupId": "sg-1", "GroupName": "n", "IpPermissions": [{"IpProtocol": "-1"}], "IpPermissionsEgress": []}]})
        if "describe-nat-gateways" in a:
            return ok({"NatGateways": [{"NatGatewayId": "nat-1", "NatGatewayAddresses": [{"AllocationId": "eipalloc-1"}]}]})
        if "describe-vpc-endpoints" in a:
            return ok({"VpcEndpoints": [{"VpcEndpointId": "vpce-1"}]})
        if "describe-vpc-peering" in a:
            return ok({"VpcPeeringConnections": []})
        if "describe-internet-gateways" in a:
            return ok({"InternetGateways": [{"InternetGatewayId": "igw-1"}]})
        if "describe-route-tables" in a:
            return ok({"RouteTables": [{"RouteTableId": "rtb-main", "Associations": [{"Main": True}]},
                                       {"RouteTableId": "rtb-1", "Associations": [{"RouteTableAssociationId": "rtbassoc-1"}]}]})
        if "describe-subnets" in a:
            return ok({"Subnets": [{"SubnetId": "subnet-1"}]})
        if "describe-volumes" in a:
            return ok({"Volumes": [{"VolumeId": "vol-1"}]})
        if "delete-vpc " in a + " ":
            self.deleted_vpc = True
        if "list-object-versions" in a:
            if any("delete-objects" in j for j in self.joined()):
                return ok({})
            return ok({"Versions": [{"Key": "k", "VersionId": "v1"}], "DeleteMarkers": [{"Key": "k", "VersionId": "v2"}]})
        return ok({})


def run(env=QA, account=QA_ID, confirm=QA_ID, runner=None, **kw):
    runner = runner or FakeAws()
    destroyed, out = [], []
    kw.setdefault("tf_destroy", destroyed.append)
    rc = down.run_down(env, account, confirm, {"AWS_CONFIG_FILE": "/x"}, str(REPO_ROOT), runner=runner, emit=out.append,
                       pause=lambda s: None, **TUNNEL, **kw)
    return rc, runner, destroyed, out


class GuardTest(unittest.TestCase):
    def test_no_confirm_refuses_and_calls_nothing(self):
        runner = FakeAws()
        with self.assertRaises(down.DownError):
            run(confirm=None, runner=runner)
        self.assertEqual(runner.calls, [])

    def test_wrong_confirm_refuses_and_calls_nothing(self):
        runner = FakeAws()
        with self.assertRaises(down.DownError):
            run(confirm="999999999999", runner=runner)
        self.assertEqual(runner.calls, [])

    def test_live_account_mismatch_changes_nothing(self):
        runner = FakeAws(live="111111111111")
        destroyed = []
        with self.assertRaises(down.DownError):
            run(runner=runner, tf_destroy=destroyed.append)
        self.assertEqual(len(runner.calls), 1)  # only STS
        self.assertEqual(destroyed, [])

    def test_accounts_map_mismatch_refuses(self):
        # the map records QA as 183172833766; a different (self-consistent) id must not pass
        runner = FakeAws(live="222222222222")
        with self.assertRaises(down.DownError) as ctx:
            run(account="222222222222", confirm="222222222222", runner=runner)
        self.assertIn("accounts-map", str(ctx.exception))
        self.assertEqual(len(runner.calls), 1)

    def test_dev_is_refused(self):
        with self.assertRaises(down.DownError):
            run(env=DEV, account="123456789012", confirm="123456789012")

    def test_accounts_map_parser(self):
        self.assertEqual(down.accounts_map_id(str(REPO_ROOT), "sumak-qa"), QA_ID)
        self.assertEqual(down.accounts_map_id(str(REPO_ROOT), "sumak-prod-core"), "369879349549")
        self.assertIsNone(down.accounts_map_id(str(REPO_ROOT), "sumak-dev"))  # masked
        self.assertIsNone(down.accounts_map_id("/nonexistent", "sumak-qa"))


class DryRunTest(unittest.TestCase):
    def test_dry_run_lists_and_never_writes(self):
        rc, runner, destroyed, out = run(confirm=None, dry_run=True)
        self.assertEqual(rc, 0)
        self.assertEqual(destroyed, [])
        text = "\n".join(out)
        self.assertIn("PLAN down qa", text)
        self.assertIn("sumak/qa/identity-svc", text)
        self.assertNotIn("sumak/prod/x", text)
        writes = [j for j in runner.joined() if any(v in j for v in (" delete-", " modify-", " release-", " revoke-", " detach-"))]
        self.assertEqual(writes, [])


class TeardownTest(unittest.TestCase):
    def test_full_order_and_actions(self):
        rc, runner, destroyed, out = run()
        self.assertEqual(rc, 0, out)
        self.assertEqual(destroyed, ["n8n-connectivity", "alb", "postgresql", "admin-access", "eks", "bastion", "network-boundaries"])
        j = runner.joined()

        def idx(s):
            return next(i for i, v in enumerate(j) if s in v)
        self.assertLess(idx("kubectl delete svc") if any("kubectl delete svc" in v for v in j) else 0, idx("modify-db-instance"))
        self.assertLess(idx("deletion_protection.enabled,Value=false"), idx("delete-repository"))
        self.assertTrue(any("--no-deletion-protection" in v for v in j))
        self.assertTrue(any("delete-repository --repository-name sumak/qa/identity-svc --force" in v for v in j))
        self.assertFalse(any("sumak/prod/x" in v and "delete" in v for v in j))
        self.assertTrue(any("delete-secret" in v and "--force-delete-without-recovery" in v for v in j))
        self.assertTrue(any("delete-nat-gateway" in v for v in j))
        self.assertTrue(any("delete-vpc-endpoints" in v for v in j))
        self.assertTrue(any("delete-security-group --group-id sg-1" in v for v in j))
        self.assertFalse(any("delete-security-group --group-id sg-d" in v for v in j))  # default group stays
        self.assertTrue(any("delete-route-table --route-table-id rtb-1" in v for v in j))
        self.assertFalse(any("rtb-main" in v and "delete" in v for v in j))
        self.assertTrue(any("delete-vpc --vpc-id vpc-1" in v for v in j))
        self.assertLess(idx("delete-vpc --vpc-id"), idx("delete-bucket"))
        self.assertIn("complete; no tagged leftovers", out[-1])

    def test_kubernetes_services_deleted_before_terraform(self):
        order = []
        runner = FakeAws()
        orig = runner.__call__

        def spy(argv, env, stdin=None):
            if argv[0] == "kubectl" and argv[1] == "delete":
                order.append("kube:" + argv[2])
            return orig(argv, env, stdin)
        rc, _r, destroyed, _o = run(runner=spy, tf_destroy=lambda root: order.append("tf:" + root))
        self.assertEqual(rc, 0)
        self.assertEqual(order[:2], ["kube:svc", "kube:pvc"])
        self.assertEqual(order[2], "tf:n8n-connectivity")

    def test_state_bucket_emptied_before_deleted(self):
        _rc, runner, _d, _o = run()
        j = runner.joined()
        self.assertLess(next(i for i, v in enumerate(j) if "delete-objects" in v), next(i for i, v in enumerate(j) if "delete-bucket" in v))
        objs = json.loads([c[0][c[0].index("--delete") + 1] for c in runner.calls if "delete-objects" in c[0]][0])
        self.assertEqual(len(objs["Objects"]), 2)  # version and delete marker

    def test_no_cluster_skips_kubernetes(self):
        rc, runner, _d, _o = run(runner=FakeAws(cluster=False))
        self.assertEqual(rc, 0)
        self.assertFalse(any(c[0][0] == "kubectl" for c in runner.calls))

    def test_prod_uses_prod_roots_and_bucket(self):
        rc, runner, destroyed, _o = run(env=PROD, account="369879349549", confirm="369879349549", runner=FakeAws(live="369879349549"))
        self.assertEqual(rc, 0)
        self.assertEqual(destroyed[:2], ["n8n", "alb"])
        self.assertTrue(any("sumak-prod-tfstate-369879349549-us-east-1" in j for j in runner.joined()))

    def test_leftovers_make_exit_1_and_are_listed(self):
        rc, _r, _d, out = run(runner=FakeAws(leftovers_after=["arn:aws:ec2:us-east-1:1:volume/vol-9"]))
        self.assertEqual(rc, 1)
        self.assertIn("LEFTOVER arn:aws:ec2:us-east-1:1:volume/vol-9", out)

    def test_terraform_failure_stops_before_manual_cleanup(self):
        runner = FakeAws()

        def boom(root):
            raise RuntimeError("destroy exploded")
        with self.assertRaises(down.DownError) as ctx:
            run(runner=runner, tf_destroy=boom)
        self.assertIn("'n8n-connectivity'", str(ctx.exception))
        self.assertFalse(any("delete-repository" in j or "delete-bucket" in j for j in runner.joined()))

    def test_destroyable_roots_exclude_prevent_destroy_roots(self):
        for env in (QA, PROD):
            t = down.Teardown(env, "1", {}, "/", None, print, None, lambda s: s)
            self.assertFalse(set(t.destroyable_roots()) & set(down.PROTECTED_ROOTS))


class CliTest(unittest.TestCase):
    def creds(self):
        p = Path(tempfile.mkdtemp()) / "credentials.env"
        p.write_text("SUMAK_QA_AWS_ACCOUNT_ID=" + QA_ID + "\nSUMAK_QA_AWS_ACCESS_KEY_ID=AKIAXXXX\n"
                     "SUMAK_QA_AWS_SECRET_ACCESS_KEY=s3cret\nSUMAK_QA_AWS_SESSION_TOKEN=tok\n")
        return str(p)

    def opts(self, **kw):
        return type("O", (), {"confirm": None, "dry_run": False, **kw})()

    def test_cli_without_confirm_refuses_before_any_aws_call(self):
        calls = []
        orig = cli.default_aws_runner
        cli.default_aws_runner = lambda *a, **k: calls.append(a) or None
        try:
            with redirect_stderr(io.StringIO()) as err:
                rc = cli._run_down("qa", self.creds(), self.opts())
        finally:
            cli.default_aws_runner = orig
        self.assertEqual(rc, 1)
        self.assertEqual(calls, [])
        self.assertIn("without --confirm", err.getvalue())

    def test_cli_wrong_confirm_refuses_before_any_aws_call(self):
        calls = []
        orig = cli.default_aws_runner
        cli.default_aws_runner = lambda *a, **k: calls.append(a) or None
        try:
            with redirect_stderr(io.StringIO()):
                rc = cli._run_down("qa", self.creds(), self.opts(confirm="111111111111"))
        finally:
            cli.default_aws_runner = orig
        self.assertEqual(rc, 1)
        self.assertEqual(calls, [])

    def test_cli_dev_refused(self):
        with redirect_stderr(io.StringIO()):
            self.assertEqual(cli._run_down("dev", self.creds(), self.opts(confirm=QA_ID)), 1)

    def test_parser_accepts_down(self):
        orig = cli._run_down
        seen = []
        cli._run_down = lambda env, path, a, **k: seen.append((env, a.confirm, a.dry_run)) or 0
        try:
            self.assertEqual(cli.main(["down", "qa", "--confirm", QA_ID]), 0)
            self.assertEqual(cli.main(["down", "qa", "--dry-run"]), 0)
        finally:
            cli._run_down = orig
        self.assertEqual(seen, [("qa", QA_ID, False), ("qa", None, True)])


if __name__ == "__main__":
    unittest.main()
