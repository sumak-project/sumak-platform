"""Unit tests for scripts/sumak/deploy.py (SCRUM-290). aws/kubectl/helm/openssl fully mocked; no cluster, no AWS."""
from __future__ import annotations

import base64
import io
import json
import logging
import os
import re
import sys
import tempfile
import unittest
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parents[1]
sys.dont_write_bytecode = True
sys.path.insert(0, str(REPO_ROOT / "scripts/sumak"))
sys.path.insert(0, str(REPO_ROOT / "tests"))
import access  # noqa: E402
import deploy  # noqa: E402
import environments  # noqa: E402
from test_sumak_access import FakePopen  # noqa: E402

QA = environments.ENVIRONMENTS["qa"]
PROD = environments.ENVIRONMENTS["prod"]
ACCOUNT = "111122223333"
DIGEST = {n: "sha256:" + ("%02x" % (i + 1)) * 32 for i, n in enumerate(deploy.NEEDS_DIGEST)}
RUNTIME_PW, MIGRATION_PW, WEBHOOK = "runtime-PW-1", "migration-PW-2", "https://n8n.example/hook/secret-path"
TUNNEL = dict(popen=FakePopen(), port_factory=lambda: 45000, probe=lambda p: True, sleep=lambda s: None)
PEM = ("-----BEGIN PRIVATE KEY-----\nS0VZ\n-----END PRIVATE KEY-----\n-----BEGIN CERTIFICATE-----\nQ0VSVA==\n-----END CERTIFICATE-----\n")


def make_repo(root: str, env: str = "qa", digests=None, skip=()):
    r = Path(root)
    files = [("infra/helm/service/Chart.yaml", "name: service\n")]
    platform = ("kafka", "keycloak", "grpc-headless") if env == "prod" else ("kafka", "rabbitmq", "keycloak", "grpc-headless")
    services = ("identity-svc", "config-svc", "citizen-profile-svc") if env == "prod" else deploy.SERVICES
    for c in platform:
        files.append(("infra/k8s/%s/%s.yaml" % (env, c), ("image: %s_IMAGE\n" % c.upper()) if c != "grpc-headless" else "kind: Service\n"))
    files.append(("infra/k8s/%s/sumak-%s-realm.json" % (env, env), '{"realm": "sumak-%s"}' % env))
    for c in services + deploy.EDGE:
        files.append(("config/%s/%s-values.yaml" % (env, c), "fullnameOverride: %s\n" % c))
    files.append(("infra/keycloak/session-spi/scripts/apply-flow.sh", "echo flow\n"))
    for rel, text in files:
        if rel in skip:
            continue
        (r / rel).parent.mkdir(parents=True, exist_ok=True)
        (r / rel).write_text(text)
    if digests is not False:
        (r / ".sumak").mkdir(exist_ok=True)
        (r / ".sumak" / ("digests-%s.json" % env)).write_text(json.dumps(DIGEST if digests is None else digests))


class Fake:
    """Records (argv, stdin); kubectl `get` answers from `present`, rollouts/waits can be made to fail."""

    def __init__(self, account=ACCOUNT, present=(), fail=None):
        self.calls, self.present, self.fail, self.account = [], set(present), fail, account

    def __call__(self, argv, env, stdin_text=None):
        self.calls.append((list(argv), stdin_text, dict(env)))
        tool = argv[0]
        if tool == "aws":
            if "sts" in argv:
                return access.Result(0, self.account + "\n", "")
            if "s3" in argv:  # n8n remote state
                return access.Result(0, json.dumps({"outputs": {"webhook_url": {"value": WEBHOOK}}}), "")
            if "ec2" in argv:
                return access.Result(0, json.dumps({"Reservations": [{"Instances": [{"InstanceId": "i-1"}]}]}), "")
            if "eks" in argv:
                return access.Result(0, json.dumps({"cluster": {"endpoint": "https://API.eks", "certificateAuthority": {"data": "Q0E="}}}), "")
            if "efs" in argv:
                broker = getattr(self, "efs_broker", "kafka")
                default_response = {"AccessPoints": [{
                    "FileSystemId": "fs-" + "a" * 17, "AccessPointId": "fsap-" + "b" * 17,
                    "LifeCycleState": "available", "Tags": [{"Key": "Name", "Value": "sumak-qa-" + broker}],
                }]}
                response = getattr(self, "efs_response", {}).get(broker, default_response)
                return access.Result(0, json.dumps(response), "")
            if "rds" in argv:
                return access.Result(0, json.dumps({"DBInstances": [{"Endpoint": {"Address": "db.rds", "Port": 5432},
                                                                      "MasterUserSecret": {"SecretArn": "arn:x"}}]}), "")
            if "secretsmanager" in argv:
                sid = argv[argv.index("--secret-id") + 1]
                return access.Result(0, (MIGRATION_PW if sid.endswith("-migration") else RUNTIME_PW) + "\n", "")
            if "ssm" in argv:
                return access.Result(0, "ssm-value-" + argv[argv.index("--name") + 1].rsplit("/", 1)[1] + "\n", "")
            return access.Result(0, "", "")
        if tool == "openssl":
            return access.Result(0, PEM, "")
        if self.fail and self.fail(argv):
            return access.Result(1, "", "boom from tool")
        if tool == "kubectl" and argv[1] == "get":
            kind_name = argv[2] + "/" + argv[3]
            if kind_name in self.present:
                body = {"data": {"EXISTING": "eA==", "NOTIFICATION_GRPC_SERVICE_TOKEN": "dG9r", "CITIZEN_GRPC_SERVICE_TOKEN": "dG9r",
                                 "INCIDENT_GRPC_SERVICE_TOKEN": "aW5j", "GEO_GRPC_SERVICE_TOKEN": "Z2Vv",
                                 "REGISTRY_GRPC_SERVICE_TOKEN": "cmVn", "REGISTRY_IMPORT_SERVICE_TOKEN": "aW1w",
                                 "VOTE_ELIGIBILITY_GRPC_SERVICE_TOKEN": "ZWxp", "BALLOT_GRPC_SERVICE_TOKEN": "YmFs",
                                 "VOTE_TALLY_GRPC_SERVICE_TOKEN": "dGFs", "ENGAGEMENT_GRPC_SERVICE_TOKEN": "ZW5n",
                                 "RABBITMQ_DEFAULT_USER": "dQ==", "RABBITMQ_DEFAULT_PASS": "cA==",
                                 "NOTIFICATION_KEYCLOAK_CLIENT_SECRET": "Yw==", "NOTIFICATION_KEYCLOAK_USER_PASSWORD": "dQ==",
                                 "IDENTITY_ADMIN_CLIENT_SECRET": "YQ=="}}
                return access.Result(0, json.dumps(body), "")
            return access.Result(1, "", "NotFound")
        return access.Result(0, "", "")

    def tools(self):
        return [c[0][0] for c in self.calls]

    def cluster_calls(self):
        return [c for c in self.calls if c[0][0] in ("kubectl", "helm")]


def run(root, fake, env=QA, account=ACCOUNT, **kw):
    out = []
    kw.setdefault("settings", {})
    injected = kw.pop("env_vars", {})
    injected = dict(injected)
    if env.name == "qa":
        injected.setdefault("SUMAK_QA_WEB_ORIGIN", "https://qa.synthetic.example")
    rc = deploy.run_deploy(env, account, {"AWS_CONFIG_FILE": "/x", **injected}, root, runner=fake, emit=out.append,
                           popen=FakePopen(), port_factory=lambda: 45000, probe=lambda p: True, sleep=lambda s: None,
                           **kw)
    return rc, out


class DeployTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.root = self.tmp.name
        self.addCleanup(self.tmp.cleanup)
        self.log = io.StringIO()
        access.setup_logging()
        self.handler = logging.StreamHandler(self.log)
        self.handler.setFormatter(logging.Formatter("%(message)s"))
        access.LOG.addHandler(self.handler)
        access.LOG.setLevel(logging.DEBUG)
        self.addCleanup(access.LOG.removeHandler, self.handler)

    # -- ordering and digest-only references
    def test_full_order_platform_services_edge(self):
        make_repo(self.root)
        fake = Fake(present={"deployment/keycloak", "deployment/kafka", "deployment/rabbitmq", "secret/keycloak-secrets",
                             "secret/grpc-service-tokens", "secret/rabbitmq-secrets"})
        rc, out = run(self.root, fake)
        self.assertEqual(rc, 0)
        helm = [c[0][2] for c in fake.calls if c[0][0] == "helm"]
        self.assertEqual(helm, list(deploy.SERVICES + deploy.EDGE))
        rollouts = [c[0][3].split("/")[1] for c in fake.calls if c[0][:3] == ["kubectl", "rollout", "status"]]
        self.assertEqual(rollouts, ["kafka", "rabbitmq", "keycloak"] + list(deploy.SERVICES + deploy.EDGE))
        # platform before first helm; services before edge; helm --wait and atomic; KUBECONFIG injected
        first_helm = next(i for i, c in enumerate(fake.calls) if c[0][0] == "helm")
        self.assertTrue(any(c[0][:2] == ["kubectl", "rollout"] and "keycloak" in c[0][3] for c in fake.calls[:first_helm]))
        h = next(c for c in fake.calls if c[0][0] == "helm")
        self.assertIn("--wait", h[0])
        self.assertIn("--atomic", h[0])
        self.assertTrue(h[2]["KUBECONFIG"].endswith("/.sumak/kube/qa/config"))
        # sts guard is the first call, before any kubectl
        self.assertIn("sts", fake.calls[0][0])
        self.assertLess(fake.tools().index("aws"), fake.tools().index("kubectl"))

    def test_qa_injects_issuer_and_internal_jwks_from_actual_placeholder_template(self):
        make_repo(self.root)
        realm_path = Path(self.root) / "infra/k8s/qa/sumak-qa-realm.json"
        realm_path.write_text((REPO_ROOT / "infra/k8s/qa/sumak-qa-realm.json").read_text())
        fake = Fake(present={"deployment/keycloak", "deployment/kafka", "deployment/rabbitmq",
                             "secret/keycloak-secrets", "secret/grpc-service-tokens", "secret/rabbitmq-secrets"})
        deploy.run_deploy(QA, ACCOUNT, {"SUMAK_QA_WEB_ORIGIN": "https://qa.example.com"}, self.root,
                          runner=fake, emit=lambda s: None, settings={}, **TUNNEL)
        calls = str(fake.calls)
        self.assertIn("https://qa.example.com/realms/sumak-qa", calls)
        self.assertIn(
            "http://keycloak.sumak-qa.svc.cluster.local:8080/realms/sumak-qa/protocol/openid-connect/certs",
            calls,
        )
        self.assertNotIn("${SUMAK_QA_WEB_ORIGIN}", calls)
        self.assertIn("${IDENTITY_ADMIN_CLIENT_SECRET}", calls)

    def test_qa_keycloak_database_credentials_are_loaded_from_runtime_secret(self):
        make_repo(self.root)
        fake = Fake()
        run(self.root, fake, only="keycloak")

        self.assertIn("rds-core-qa/keycloak-runtime",
                      [c[0][c[0].index("--secret-id") + 1] for c in fake.calls
                       if c[0][0] == "aws" and "secretsmanager" in c[0]])
        manifest = next(json.loads(stdin) for argv, stdin, _env in fake.calls
                        if argv[:3] == ["kubectl", "apply", "--server-side"] and stdin
                        and '"kind": "Secret"' in stdin and '"keycloak-db"' in stdin)
        self.assertEqual(manifest["stringData"], {
            "KC_DB_URL": "jdbc:postgresql://db.rds:5432/sumak_keycloak?sslmode=require",
            "KC_DB_USERNAME": "keycloak_runtime",
            "KC_DB_PASSWORD": RUNTIME_PW,
        })
        self.assertNotIn(MIGRATION_PW, json.dumps(manifest))

    def test_prod_keycloak_does_not_read_or_create_qa_database_secret(self):
        make_repo(self.root, env="prod")
        fake = Fake(account="444455556666")
        run(self.root, fake, env=PROD, account="444455556666", only="keycloak")
        self.assertFalse(any("rds-core-prod/keycloak-runtime" in " ".join(argv)
                             or "rds-core-qa/keycloak-runtime" in " ".join(argv)
                             for argv, _stdin, _env in fake.calls))
        self.assertFalse(any(stdin and '"keycloak-db"' in stdin
                             for _argv, stdin, _env in fake.calls))

    def test_qa_origin_missing_or_invalid_is_rejected_without_external_calls(self):
        make_repo(self.root)
        for origin in (None, "", "http://qa.example.com", "https://example.com", "not a URL"):
            with self.subTest(origin=origin):
                fake = Fake()
                realm_path = Path(self.root) / "infra/k8s/qa/sumak-qa-realm.json"
                realm_path.write_text((REPO_ROOT / "infra/k8s/qa/sumak-qa-realm.json").read_text())
                env = {"SUMAK_QA_WEB_ORIGIN": "https://qa.synthetic.example"}
                if origin is None:
                    env.pop("SUMAK_QA_WEB_ORIGIN")
                else:
                    env["SUMAK_QA_WEB_ORIGIN"] = origin
                with self.assertRaises(deploy.DeployError):
                    deploy.run_deploy(QA, ACCOUNT, env, self.root, runner=fake, emit=lambda s: None,
                                      settings={}, **TUNNEL)
                self.assertEqual(fake.calls, [])

    def test_qa_origin_is_required_for_edge_only_deploy_without_external_calls(self):
        make_repo(self.root)
        for component in ("keycloak", "identity-svc", "bff-admin", "api-gateway"):
            with self.subTest(component=component):
                fake = Fake()
                with self.assertRaises(deploy.DeployError):
                    deploy.run_deploy(
                        QA, ACCOUNT, {"AWS_CONFIG_FILE": "/x"}, self.root, only=component,
                        runner=fake, emit=lambda s: None, settings={}, **TUNNEL
                    )
                self.assertEqual(fake.calls, [])

    def test_images_are_digest_only(self):
        make_repo(self.root)
        fake = Fake(present={"deployment/keycloak", "secret/grpc-service-tokens"})
        run(self.root, fake)
        reg = "%s.dkr.ecr.us-east-1.amazonaws.com/sumak/qa" % ACCOUNT
        for argv, stdin, _e in fake.calls:
            if argv[0] == "helm":
                comp = argv[2]
                self.assertIn("image.repository=%s/%s" % (reg, comp), argv)
                self.assertIn("image.digest=" + DIGEST[comp], argv)
        text = "\n".join((c[1] or "") for c in fake.calls)
        for img in re.findall(r'"image": "([^"]+)"|image: (\S+)', text):
            ref = img[0] or img[1]
            self.assertRegex(ref, r"^%s/[a-z-]+@sha256:[0-9a-f]{64}$" % re.escape(reg))
        self.assertIn("kafka@" + DIGEST["kafka"], text)
        self.assertNotRegex(text, r"image: \S+:(latest|[a-z0-9.]+)$")

    def test_qa_brokers_resolve_and_render_static_efs_handles(self):
        make_repo(self.root)
        for broker in ("kafka", "rabbitmq"):
            with self.subTest(broker=broker):
                make_repo(self.root)
                template = Path(self.root) / ("infra/k8s/qa/" + broker + ".yaml")
                template.write_text((REPO_ROOT / "infra/k8s/qa" / (broker + ".yaml")).read_text())
                fake = Fake()
                fake.efs_broker = broker
                fake.efs_response = {broker: {"AccessPoints": [{
                    "FileSystemId": "fs-" + "a" * 17, "AccessPointId": "fsap-" + "b" * 17,
                    "LifeCycleState": "available", "Tags": [{"Key": "Name", "Value": "sumak-qa-" + broker}],
                }]}}
                run(self.root, fake, only=broker)
                rendered = "\n".join(stdin or "" for _argv, stdin, _env in fake.calls)
                self.assertIn("fs-" + "a" * 17 + "::fsap-" + "b" * 17, rendered)
                self.assertNotIn("BROKER_VOLUME_HANDLE", rendered)
                self.assertIn("KAFKA_LOG_DIRS", rendered) if broker == "kafka" else self.assertIn('hostname: rabbitmq', rendered)
                self.assertIn("mountPath:", rendered)
                self.assertTrue(any("efs" in argv and "describe-access-points" in argv
                                    for argv, _stdin, _env in fake.calls))

    def test_qa_broker_rejects_missing_or_ambiguous_access_points(self):
        make_repo(self.root)
        cases = ({"AccessPoints": []}, {"AccessPoints": [
            {"FileSystemId": "fs-" + "a" * 17, "AccessPointId": "fsap-" + "b" * 17,
             "LifeCycleState": "available", "Tags": [{"Key": "Name", "Value": "sumak-qa-kafka"}]},
            {"FileSystemId": "fs-" + "c" * 17, "AccessPointId": "fsap-" + "d" * 17,
             "LifeCycleState": "available", "Tags": [{"Key": "Name", "Value": "sumak-qa-kafka"}]},
        ]})
        for response in cases:
            with self.subTest(response=response):
                make_repo(self.root)
                template = Path(self.root) / "infra/k8s/qa/kafka.yaml"
                template.write_text("kind: Deployment\nimage: KAFKA_IMAGE\nvolume: BROKER_VOLUME_HANDLE\n")
                fake = Fake()
                fake.efs_broker = "kafka"
                fake.efs_response = {"kafka": response}
                with self.assertRaises(deploy.DeployError):
                    run(self.root, fake, only="kafka")

    # -- digest / files abort before any call
    def test_missing_digest_aborts_with_no_calls(self):
        d = dict(DIGEST)
        del d["config-svc"]
        make_repo(self.root, digests=d)
        fake = Fake()
        with self.assertRaises(deploy.DeployError) as cm:
            run(self.root, fake)
        self.assertIn("config-svc", str(cm.exception))
        self.assertEqual(fake.calls, [])

    def test_malformed_digest_aborts_with_no_calls(self):
        for bad in ("sha256:abc", "latest", "sha256:" + "G" * 64, "SHA256:" + "a" * 64):
            d = dict(DIGEST, **{"api-gateway": bad})
            make_repo(self.root, digests=d)
            fake = Fake()
            with self.assertRaises(deploy.DeployError) as cm:
                run(self.root, fake)
            self.assertIn("api-gateway", str(cm.exception))
            self.assertEqual(fake.calls, [])

    def test_missing_digest_file(self):
        make_repo(self.root, digests=False)
        fake = Fake()
        with self.assertRaises(deploy.DeployError) as cm:
            run(self.root, fake)
        self.assertIn("sumak images qa", str(cm.exception))
        self.assertEqual(fake.calls, [])

    # -- failures
    def test_rollout_failure_stops_and_names_component(self):
        make_repo(self.root)
        fake = Fake(present={"deployment/keycloak"},
                    fail=lambda a: a[:3] == ["kubectl", "rollout", "status"] and a[3] == "deployment/config-svc")
        with self.assertRaises(deploy.DeployError) as cm:
            run(self.root, fake)
        self.assertIn("config-svc", str(cm.exception))
        self.assertIn("identity-svc", str(cm.exception))  # reported as completed
        helm = [c[0][2] for c in fake.calls if c[0][0] == "helm"]
        self.assertEqual(helm, ["identity-svc", "config-svc"])  # nothing after the failure
        self.assertNotIn("api-gateway", "".join(c[0][2] for c in fake.calls if c[0][0] == "helm"))

    def test_helm_failure_names_component(self):
        make_repo(self.root)
        fake = Fake(present={"deployment/keycloak"}, fail=lambda a: a[0] == "helm" and a[2] == "bff-admin")
        with self.assertRaises(deploy.DeployError) as cm:
            run(self.root, fake, only="bff-admin,api-gateway")
        self.assertIn("bff-admin", str(cm.exception))
        self.assertNotIn("api-gateway", [c[0][2] for c in fake.calls if c[0][0] == "helm"])

    def _stuck_fake(self, last_status):
        """helm upgrade of api-gateway fails once with a stuck release; `helm history` reports `last_status`."""
        state = {"stuck": True}

        class Stuck(Fake):
            def __call__(inner, argv, env, stdin_text=None):
                res = super().__call__(argv, env, stdin_text)
                if argv[0] == "helm" and argv[1] == "upgrade" and argv[2] == "api-gateway" and state["stuck"]:
                    state["stuck"] = False
                    return access.Result(1, "", "Error: UPGRADE FAILED: another operation (install/upgrade/rollback) is in progress")
                if argv[0] == "helm" and argv[1] == "history":
                    rows = [{"revision": 1, "status": "superseded"}, {"revision": 2, "status": "deployed"}] \
                        if last_status == "pending-upgrade" else []
                    rows.append({"revision": len(rows) + 1, "status": last_status})
                    return access.Result(0, json.dumps(rows), "")
                return res

        return Stuck(present={"deployment/keycloak"})

    def test_stuck_pending_install_release_is_uninstalled_and_retried(self):
        make_repo(self.root)
        fake = self._stuck_fake("pending-install")
        rc, _ = run(self.root, fake, only="api-gateway")
        helm = [c[0][1] for c in fake.calls if c[0][0] == "helm" and c[0][2] == "api-gateway"]
        self.assertEqual(helm, ["upgrade", "history", "uninstall", "upgrade"])

    def test_stuck_pending_upgrade_release_is_rolled_back_and_retried(self):
        make_repo(self.root)
        fake = self._stuck_fake("pending-upgrade")
        rc, _ = run(self.root, fake, only="api-gateway")
        calls = [c[0] for c in fake.calls if c[0][0] == "helm" and c[0][2] == "api-gateway"]
        self.assertEqual([c[1] for c in calls], ["upgrade", "history", "rollback", "upgrade"])
        self.assertEqual(calls[2][3], "2")  # last deployed revision

    def test_wrong_account_stops_before_cluster(self):
        make_repo(self.root)
        fake = Fake(account="999999999999")
        with self.assertRaises(deploy.DeployError):
            run(self.root, fake)
        self.assertEqual(fake.cluster_calls(), [])
        self.assertNotIn("ssm", [a for c in fake.calls for a in c[0]])

    # -- prod
    def test_prod_fails_fast_listing_missing_files(self):
        make_repo(self.root, env="prod", skip=("config/prod/api-gateway-values.yaml", "infra/k8s/prod/kafka.yaml"))
        fake = Fake()
        with self.assertRaises(deploy.DeployError) as cm:
            run(self.root, fake, env=PROD)
        msg = str(cm.exception)
        self.assertIn("config/prod/api-gateway-values.yaml", msg)
        self.assertIn("infra/k8s/prod/kafka.yaml", msg)
        self.assertEqual(fake.calls, [])

    def test_prod_inventory_excludes_forbidden_explicit_components(self):
        for component in ("notification-svc", "rabbitmq"):
            with self.subTest(component=component):
                with self.assertRaises(deploy.DeployError):
                    deploy.select_components(component, "prod")

    def test_prod_full_components_are_seven_images_and_headless(self):
        expected = ["kafka", "keycloak", "grpc-headless", "identity-svc", "config-svc",
                    "citizen-profile-svc", "bff-admin", "api-gateway"]
        self.assertEqual(deploy.select_components(None, "prod"), expected)
        self.assertEqual(deploy.select_components(None, "qa"), list(deploy.ALL_COMPONENTS))

    def test_prod_rollout_does_not_create_notification_rabbit_or_events_job(self):
        for existing in (False, True):
            with self.subTest(existing_secret=existing):
                make_repo(self.root, env="prod")
                present = {"deployment/keycloak", "deployment/kafka", "secret/grpc-service-tokens"}
                if existing:
                    present.add("secret/keycloak-secrets")
                fake = Fake(account="444455556666", present=present)
                rc, _ = run(self.root, fake, env=PROD, account="444455556666")
                self.assertEqual(rc, 0)
                rendered = "\n".join((stdin or "") for _argv, stdin, _env in fake.calls)
                self.assertNotIn("notification-svc", rendered)
                self.assertNotIn("rabbitmq", rendered)
                self.assertNotIn("keycloak-events-init", rendered)
                self.assertNotIn("NOTIFICATION_GRPC_SERVICE_TOKEN", rendered)
                self.assertNotIn("notification-svc", " ".join(a for call, _s, _e in fake.calls for a in call))
                if existing:
                    self.assertFalse(any("NOTIFICATION_GRPC_SERVICE_TOKEN" in (stdin or "")
                                         for _argv, stdin, _env in fake.calls))

    def test_single_session_flow_is_applied_to_the_qa_web_client_only(self):
        for env, account, expected in ((None, None, True), (PROD, "444455556666", False)):
            with self.subTest(expected=expected):
                make_repo(self.root, env="prod" if env else "qa")
                present = {"deployment/keycloak", "deployment/kafka", "secret/grpc-service-tokens"}
                fake = Fake(present=present, **({"account": account} if account else {}))
                run(self.root, fake, only="keycloak", **({"env": env, "account": account} if env else {}))
                rendered = "\n".join((stdin or "") for _argv, stdin, _env in fake.calls)
                self.assertEqual("keycloak-session-flow" in rendered, expected)
                if expected:
                    self.assertIn('"value": "sumak-qa-web"', rendered)
                    self.assertIn("loginTheme=sumak", rendered)

    def test_prod_wrong_sts_account_stops_before_cluster(self):
        make_repo(self.root, env="prod")
        fake = Fake(account="999999999999")
        with self.assertRaises(deploy.DeployError):
            run(self.root, fake, env=PROD, account="444455556666")
        self.assertEqual(fake.cluster_calls(), [])

    def test_prod_when_complete_uses_prod_namespace_and_registry(self):
        make_repo(self.root, env="prod")
        fake = Fake(account="444455556666", present={"deployment/keycloak"})
        rc, _ = run(self.root, fake, env=PROD, account="444455556666", only="api-gateway")
        self.assertEqual(rc, 0)
        helm = next(c[0] for c in fake.calls if c[0][0] == "helm")
        self.assertIn("sumak-prod", helm)
        self.assertIn("image.repository=444455556666.dkr.ecr.us-east-1.amazonaws.com/sumak/prod/api-gateway", helm)

    # -- --only / --dry-run / --skip-wait
    def test_only_selects_and_keeps_fixed_order(self):
        make_repo(self.root)
        fake = Fake(present={"deployment/keycloak"})
        run(self.root, fake, only="api-gateway,config-svc")
        self.assertEqual([c[0][2] for c in fake.calls if c[0][0] == "helm"], ["config-svc", "api-gateway"])
        self.assertEqual([c for c in fake.calls if c[0][:2] == ["kubectl", "rollout"] and "kafka" in " ".join(c[0])], [])
        with self.assertRaises(deploy.DeployError):
            run(self.root, Fake(), only="nope")

    def test_dry_run_makes_no_calls(self):
        make_repo(self.root)
        fake = Fake()
        rc, out = run(self.root, fake, dry_run=True)
        self.assertEqual(rc, 0)
        self.assertEqual(fake.calls, [])
        self.assertTrue(any("PLAN edge: api-gateway" in l for l in out))

    def test_dry_run_still_validates_digests(self):
        make_repo(self.root, digests={})
        with self.assertRaises(deploy.DeployError):
            run(self.root, Fake(), dry_run=True)

    def test_skip_wait_drops_helm_wait_and_rollout_status(self):
        make_repo(self.root)
        fake = Fake(present={"deployment/keycloak"})
        run(self.root, fake, only="identity-svc", skip_wait=True)
        h = next(c[0] for c in fake.calls if c[0][0] == "helm")
        self.assertNotIn("--wait", h)
        self.assertNotIn("--atomic", h)
        self.assertEqual([c for c in fake.calls if c[0][:3] == ["kubectl", "rollout", "status"]], [])
        self.assertTrue(any(c[0][:2] == ["kubectl", "wait"] for c in fake.calls))  # the migration is still awaited

    # -- secrets
    def test_no_secret_in_argv_or_logs(self):
        make_repo(self.root)
        fake = Fake(present={"deployment/keycloak", "deployment/kafka", "deployment/rabbitmq", "secret/keycloak-secrets",
                             "secret/grpc-service-tokens", "secret/rabbitmq-secrets"})
        settings = {"NOTIFY_WEBHOOK_URL": WEBHOOK, "NOTIFY_AWS_ACCOUNT_ID": ACCOUNT}
        run(self.root, fake, settings=settings)
        bad = [RUNTIME_PW, MIGRATION_PW, WEBHOOK, "ssm-value-", "S0VZ", "BEGIN PRIVATE KEY"]
        for argv, _stdin, _env in fake.calls:
            blob = " ".join(argv)
            for s in bad:
                self.assertNotIn(s, blob)
        for s in bad:
            self.assertNotIn(s, self.log.getvalue())
        stdins = "\n".join((c[1] or "") for c in fake.calls)
        self.assertIn(RUNTIME_PW, stdins)  # secrets do travel, but only on stdin
        self.assertIn(WEBHOOK, stdins)
        for c in fake.calls:
            if c[0][:2] == ["kubectl", "patch"]:
                self.assertEqual(c[0][-2:], ["--patch-file", "/dev/stdin"])

    def test_qa_identity_gets_a_generated_gad_reference_key_and_prod_does_not(self):
        make_repo(self.root)
        fake = Fake(present={"secret/keycloak-secrets", "secret/grpc-service-tokens"})
        run(self.root, fake, only="identity-svc")
        patched = [json.loads(c[1]) for c in fake.calls
                   if c[0][:2] == ["kubectl", "patch"] and "identity-svc-db" in c[0] and c[1]]
        keys = [k for p in patched for k in (p.get("stringData") or {})]
        self.assertIn(deploy.GAD_REFERENCE_KEY, keys)

        make_repo(self.root, env="prod")
        prod = Fake(account="444455556666")
        run(self.root, prod, env=PROD, account="444455556666", only="identity-svc")
        self.assertNotIn(deploy.GAD_REFERENCE_KEY, json.dumps([c[1] for c in prod.calls if c[1]]))

    def test_generated_secrets_only_add_missing_keys(self):
        make_repo(self.root)
        fake = Fake(present={"secret/rabbitmq-secrets", "secret/keycloak-secrets", "secret/grpc-service-tokens"})
        run(self.root, fake, only="kafka,rabbitmq,keycloak")
        # all keys exist in the fake except none of ours named EXISTING -> still, existing real keys are not re-patched
        patches = [json.loads(c[1]) for c in fake.calls if c[0][:2] == ["kubectl", "patch"] and "rabbitmq-secrets" in c[0]]
        self.assertEqual(patches, [])  # RABBITMQ_DEFAULT_USER/PASS already present: no rotation

    def test_gateway_tls_created_once_from_stdout(self):
        make_repo(self.root)
        fake = Fake(present={"deployment/keycloak"})
        run(self.root, fake, only="api-gateway")
        self.assertIn("openssl", fake.tools())
        applied = [json.loads(c[1]) for c in fake.calls if c[1] and '"kubernetes.io/tls"' in c[1]]
        self.assertEqual(len(applied), 1)
        self.assertEqual(sorted(applied[0]["data"]), ["tls.crt", "tls.key"])
        fake2 = Fake(present={"deployment/keycloak", "secret/api-gateway-tls"})
        run(self.root, fake2, only="api-gateway")
        self.assertNotIn("openssl", fake2.tools())

    def test_webhook_must_be_https_and_absent_is_skipped(self):
        make_repo(self.root)
        fake = Fake()
        with self.assertRaises(deploy.DeployError):
            run(self.root, fake, only="config-svc", settings={"NOTIFY_WEBHOOK_URL": "http://x", "NOTIFY_AWS_ACCOUNT_ID": ACCOUNT})
        self.assertEqual(fake.calls, [])
    def test_webhook_url_and_account_come_from_the_n8n_state(self):
        make_repo(self.root)
        fake = Fake(present={"deployment/keycloak", "secret/grpc-service-tokens"})
        run(self.root, fake, only="config-svc,notification-svc,api-gateway")
        state = next(c[0] for c in fake.calls if "s3" in c[0])
        self.assertIn("s3://sumak-qa-tfstate-" + ACCOUNT + "-us-east-1/us-east-1/qa/n8n/terraform.tfstate", state)
        patches = [json.loads(c[1]) for c in fake.calls if c[0][:3] == ["kubectl", "patch", "secret"]]
        keys = {k: v for p in patches for k, v in p.get("stringData", {}).items()}
        self.assertEqual(keys["SUMAK_NOTIFY_WEBHOOK_URL"], WEBHOOK)
        self.assertEqual(keys["NOTIFICATION_N8N_WEBHOOK_URL"], WEBHOOK)
        gateway = next(json.loads(c[1]) for c in fake.calls if c[1] and '"api-gateway-notify"' in c[1]
                       and c[0][:2] == ["kubectl", "apply"])
        self.assertEqual(base64.b64decode(gateway["data"]["SUMAK_NOTIFY_WEBHOOK_URL"]).decode(), WEBHOOK)
        self.assertNotIn(WEBHOOK, self.log.getvalue())

    def test_missing_n8n_state_stops_before_the_cluster(self):
        make_repo(self.root)

        class NoState(Fake):
            def __call__(self, argv, env, stdin_text=None):
                if "s3" in argv:
                    return access.Result(1, "", "NoSuchKey")
                return super().__call__(argv, env, stdin_text)

        fake = NoState()
        with self.assertRaisesRegex(deploy.DeployError, "sumak apply qa"):
            run(self.root, fake, only="config-svc")
        self.assertEqual(fake.cluster_calls(), [])

    def test_components_without_notifications_do_not_read_the_n8n_state(self):
        make_repo(self.root)
        fake = Fake()
        run(self.root, fake, only="kafka")
        self.assertNotIn("s3", [a for c in fake.calls for a in c[0]])

    # -- SCRUM-305: "Connect with Telegram"
    def test_telegram_link_secrets_and_private_node_port(self):
        make_repo(self.root)
        fake = Fake(present={"deployment/keycloak", "secret/grpc-service-tokens"})
        run(self.root, fake, only="notification-svc", settings={"NOTIFICATION_TELEGRAM_BOT_USERNAME": "synthetic_bot"})
        stdin = [c[1] for c in fake.cluster_calls() if c[1]]
        self.assertTrue(any('"NOTIFICATION_TELEGRAM_BOT_USERNAME": "synthetic_bot"' in s for s in stdin))
        secrets_patch = [s for s in stdin if "NOTIFICATION_TELEGRAM_INBOUND_SECRET" in s]
        self.assertIn("ssm-value-telegram-link-hmac-key", secrets_patch[0])
        service = [json.loads(s) for s in stdin if "notification-svc-link" in s]
        self.assertEqual(service[0]["spec"]["ports"][0]["nodePort"], deploy.TELEGRAM_LINK_NODE_PORT)
        self.assertNotIn("ssm-value-telegram-link", " ".join(" ".join(c[0]) for c in fake.calls) + self.log.getvalue())

    def test_telegram_link_is_skipped_without_the_path_and_warns_without_a_bot(self):
        class NoPath(Fake):
            def __call__(self, argv, env, stdin_text=None):
                if "/sumak/qa/n8n/telegram-link-url" in argv:
                    return access.Result(255, "", "ParameterNotFound")
                return super().__call__(argv, env, stdin_text)

        make_repo(self.root)
        fake = NoPath(present={"deployment/keycloak", "secret/grpc-service-tokens"})
        _, out = run(self.root, fake, only="notification-svc")
        self.assertFalse(any("NOTIFICATION_TELEGRAM_INBOUND" in (c[1] or "") for c in fake.calls))
        self.assertIn("NOTIFICATION_TELEGRAM_BOT_USERNAME is not set", "\n".join(out))
        self.assertIn("linking disabled", "\n".join(out))

    # -- SCRUM-306: Firebase web push
    def test_firebase_web_config_reaches_the_gateway_only(self):
        make_repo(self.root)
        fake = Fake(present={"deployment/keycloak"})
        settings = {"SUMAK_FIREBASE_" + n: "synthetic-" + n for n in deploy.FIREBASE_NAMES}
        run(self.root, fake, only="api-gateway", settings=settings)
        maps = [c[1] for c in fake.cluster_calls() if c[1] and "api-gateway-env" in c[1]]
        self.assertEqual(json.loads(maps[0])["data"]["GATEWAY_FIREBASE_VAPID_KEY"], "synthetic-VAPID_KEY")

    def test_partial_firebase_config_aborts_before_any_call(self):
        make_repo(self.root)
        fake = Fake()
        with self.assertRaisesRegex(deploy.DeployError, "SUMAK_FIREBASE_VAPID_KEY"):
            run(self.root, fake, only="api-gateway", settings={"SUMAK_FIREBASE_" + n: "x" for n in deploy.FIREBASE_NAMES[:-1]})
        self.assertEqual(fake.calls, [])

    def test_fcm_credential_becomes_a_mounted_secret_and_never_leaks(self):
        make_repo(self.root)
        path = Path(self.root) / "sa.json"
        path.write_text(json.dumps({"type": "service_account", "private_key": "SYNTHETIC-PRIVATE"}))
        fake = Fake(present={"deployment/keycloak", "secret/grpc-service-tokens"})
        run(self.root, fake, only="notification-svc", settings={deploy.FCM_FILE_SETTING: str(path)})
        stdin = [c[1] for c in fake.cluster_calls() if c[1]]
        self.assertTrue(any('"notification-fcm"' in s and "SYNTHETIC-PRIVATE" in s for s in stdin))
        self.assertTrue(any('"NOTIFICATION_FCM_CREDENTIAL_FILE": "/etc/sumak/fcm/credential.json"' in s for s in stdin))
        helm = next(c[0] for c in fake.calls if c[0][0] == "helm")
        self.assertIn("secretFile.name=notification-fcm", helm)
        everything = " ".join(" ".join(c[0]) for c in fake.calls) + self.log.getvalue()
        self.assertNotIn("SYNTHETIC-PRIVATE", everything)

    def test_fcm_mount_is_kept_when_the_secret_exists_and_bad_files_abort(self):
        make_repo(self.root)
        fake = Fake(present={"deployment/keycloak", "secret/grpc-service-tokens", "secret/notification-fcm"})
        run(self.root, fake, only="notification-svc")
        self.assertIn("secretFile.name=notification-fcm", next(c[0] for c in fake.calls if c[0][0] == "helm"))
        with self.assertRaisesRegex(deploy.DeployError, deploy.FCM_FILE_SETTING):
            run(self.root, Fake(), only="notification-svc", settings={deploy.FCM_FILE_SETTING: self.root + "/absent"})

    def test_db_names_consistent_with_db_bootstrap(self):
        import db_bootstrap
        make_repo(self.root)
        fake = Fake(present={"deployment/keycloak", "secret/grpc-service-tokens"})
        run(self.root, fake, only=",".join(deploy.SERVICES))
        ids = [c[0][c[0].index("--secret-id") + 1] for c in fake.calls if "secretsmanager" in c[0]]
        for p, _d, s in db_bootstrap.SERVICES:
            self.assertIn("rds-core-qa/%s-runtime" % p.replace("_", "-"), ids)
            self.assertIn("rds-core-qa/%s-migration" % p.replace("_", "-"), ids)
        cm = [json.loads(c[1]) for c in fake.calls if c[1] and '"kind": "ConfigMap"' in c[1] and "identity-svc-env" in c[1]][0]
        self.assertEqual(cm["data"]["IDENTITY_DB_URL"], "jdbc:postgresql://db.rds:5432/sumak_identity?sslmode=require")

    # -- citizen incident flow (SCRUM-342)
    def _manifests(self, fake, kind, name):
        found = [json.loads(s) for _a, s, _e in fake.calls if s and s.startswith("{")]
        return [m for m in found if m.get("kind") == kind and m["metadata"]["name"] == name]

    def _migration_env(self, fake, component):
        job = self._manifests(fake, "Job", component + "-migration")[0]
        return {e["name"]: e["value"] for e in job["spec"]["template"]["spec"]["containers"][0]["env"]}

    def test_incident_and_geo_config_migration_and_prefixed_topics(self):
        make_repo(self.root)
        fake = Fake(present={"deployment/keycloak", "deployment/kafka", "secret/grpc-service-tokens"})
        run(self.root, fake, only="notification-svc,incident-svc,geo-svc,bff-admin")
        incident = self._manifests(fake, "ConfigMap", "incident-svc-env")[0]["data"]
        self.assertEqual(incident["INCIDENT_DB_URL"], "jdbc:postgresql://db.rds:5432/sumak_incident_write?sslmode=require")
        self.assertEqual(incident["INCIDENT_OUTBOX_RELAY_ENABLED"], "true")
        self.assertEqual(incident["INCIDENT_KAFKA_BOOTSTRAP_SERVERS"], "kafka.sumak-qa.svc.cluster.local:9092")
        geo = self._manifests(fake, "ConfigMap", "geo-svc-env")[0]["data"]
        self.assertEqual(geo["GEO_KAFKA_ENABLED"], "true")
        self.assertEqual(self._migration_env(fake, "incident-svc")["INCIDENT_KAFKA_BOOTSTRAP_SERVERS"], "")
        flags = self._migration_env(fake, "geo-svc")
        self.assertEqual(flags["GEO_KAFKA_ENABLED"], "false")
        self.assertEqual(flags["GEO_FLYWAY_LOCATIONS"], "classpath:db/migration,classpath:db/seed")  # QA seeds by default
        topics = self._manifests(fake, "ConfigMap", "notification-svc-env")[0]["data"]["NOTIFICATION_KAFKA_TOPICS"]
        self.assertIn(",qa.sumak.incident.incident-status-changed.v1", topics)
        env = self._manifests(fake, "ConfigMap", "bff-admin-env")[0]["data"]
        self.assertEqual(env["BFF_ADMIN_GEO_GRPC_TARGET"], "dns:///geo-svc-headless.sumak-qa.svc.cluster.local:9090")
        self.assertEqual(env["BFF_ADMIN_INCIDENT_GRPC_TARGET"],
                         "dns:///incident-svc-headless.sumak-qa.svc.cluster.local:9090")
        tokens = self._manifests(fake, "Secret", "bff-admin-secrets")[0]["data"]
        self.assertEqual((tokens["BFF_ADMIN_INCIDENT_GRPC_SERVICE_TOKEN"], tokens["BFF_ADMIN_GEO_GRPC_SERVICE_TOKEN"]),
                         ("aW5j", "Z2Vv"))

    def test_synthetic_parish_seed_is_opt_in(self):
        make_repo(self.root)
        fake = Fake(present={"secret/grpc-service-tokens"})
        run(self.root, fake, only="geo-svc", settings={deploy.GEO_SEED_SETTING: "true"})
        self.assertEqual(self._migration_env(fake, "geo-svc")["GEO_FLYWAY_LOCATIONS"],
                         "classpath:db/migration,classpath:db/seed")

    def test_qa_platform_generates_the_new_grpc_tokens(self):
        make_repo(self.root)
        fake = Fake()
        run(self.root, fake, only="grpc-headless")
        keys = {k for _a, s, _e in fake.calls if s and '"stringData"' in s for k in json.loads(s)["stringData"]}
        self.assertLessEqual({"INCIDENT_GRPC_SERVICE_TOKEN", "GEO_GRPC_SERVICE_TOKEN"}, keys)

    # -- works-svc (SCRUM-361)
    def test_works_svc_is_a_registered_qa_component(self):
        self.assertIn("works-svc", deploy.SERVICES)
        self.assertIn("works-svc", deploy.ALL_COMPONENTS)
        self.assertEqual(deploy.SERVICE_KEY["works-svc"], "works")
        self.assertEqual(deploy.DATABASE["works"], "sumak_works_write")

    def test_works_svc_config_migration_and_runtime_secret(self):
        make_repo(self.root)
        fake = Fake(present={"deployment/keycloak", "deployment/kafka", "secret/grpc-service-tokens"})
        run(self.root, fake, only="works-svc")
        data = self._manifests(fake, "ConfigMap", "works-svc-env")[0]["data"]
        self.assertEqual(data["WORKS_DB_URL"], "jdbc:postgresql://db.rds:5432/sumak_works_write?sslmode=require")
        self.assertEqual(data["WORKS_IDENTITY_GRPC_TARGET"], "identity-svc.sumak-qa.svc.cluster.local:9090")
        self.assertEqual(data["WORKS_IDENTITY_GRPC_ALLOW_PLAINTEXT"], "true")
        self.assertEqual(data["WORKS_OUTBOX_RELAY_ENABLED"], "true")
        self.assertEqual(data["WORKS_KAFKA_BOOTSTRAP_SERVERS"], "kafka.sumak-qa.svc.cluster.local:9092")
        self.assertFalse([k for k in data if k.startswith("NOTIFICATION_")])
        flags = self._migration_env(fake, "works-svc")
        self.assertEqual(flags["WORKS_OUTBOX_RELAY_ENABLED"], "false")
        self.assertEqual(flags["WORKS_GRPC_ENABLED"], "false")
        self.assertEqual(flags["SPRING_PROFILES_ACTIVE"], "migration")
        self.assertFalse([k for k in flags if k.startswith("NOTIFICATION_")])
        self.assertNotIn("WORKS_GRPC_SERVICE_TOKEN", flags)
        secret = self._manifests(fake, "Secret", "works-svc-db")[0]
        self.assertEqual(secret["stringData"]["WORKS_DB_USERNAME"], "works_runtime")
        self.assertNotIn("WORKS_GRPC_SERVICE_TOKEN", json.dumps(secret))

    def test_works_svc_without_kafka_keeps_the_relay_off(self):
        make_repo(self.root)
        fake = Fake(present={"deployment/keycloak", "secret/grpc-service-tokens"})
        run(self.root, fake, only="works-svc")
        data = self._manifests(fake, "ConfigMap", "works-svc-env")[0]["data"]
        self.assertNotEqual(data.get("WORKS_OUTBOX_RELAY_ENABLED"), "true")

    # -- budget-svc (SCRUM-367)
    def test_budget_svc_is_a_registered_qa_component(self):
        self.assertIn("budget-svc", deploy.SERVICES)
        self.assertEqual(deploy.SERVICE_KEY["budget-svc"], "budget")
        self.assertEqual(deploy.DATABASE["budget"], "sumak_budget_write")

    def test_budget_svc_config_flags_off_and_runtime_secret(self):
        make_repo(self.root)
        fake = Fake(present={"deployment/keycloak", "deployment/kafka", "secret/grpc-service-tokens"})
        run(self.root, fake, only="budget-svc")
        data = self._manifests(fake, "ConfigMap", "budget-svc-env")[0]["data"]
        self.assertEqual(data["BUDGET_DB_URL"], "jdbc:postgresql://db.rds:5432/sumak_budget_write?sslmode=require")
        self.assertEqual(data["BUDGET_IDENTITY_GRPC_TARGET"], "identity-svc.sumak-qa.svc.cluster.local:9090")
        self.assertEqual(data["BUDGET_OUTBOX_RELAY_ENABLED"], "true")
        for flag in ("BUDGET_FUNDS_KAFKA_ENABLED", "BUDGET_READ_ENABLED", "BUDGET_READ_KAFKA_ENABLED"):
            self.assertNotIn(flag, data)  # consumers stay off (application.yml default false)
        flags = self._migration_env(fake, "budget-svc")
        self.assertEqual(flags["BUDGET_OUTBOX_RELAY_ENABLED"], "false")
        self.assertEqual(flags["BUDGET_GRPC_ENABLED"], "false")
        secret = self._manifests(fake, "Secret", "budget-svc-db")[0]
        self.assertEqual(secret["stringData"]["BUDGET_DB_USERNAME"], "budget_runtime")

    def test_bff_admin_gets_budget_and_works_targets_without_tokens(self):
        make_repo(self.root)
        fake = Fake(present={"deployment/keycloak", "secret/grpc-service-tokens"})
        run(self.root, fake, only="bff-admin")
        env = self._manifests(fake, "ConfigMap", "bff-admin-env")[0]["data"]
        self.assertEqual(env["BFF_ADMIN_BUDGET_GRPC_TARGET"], "dns:///budget-svc-headless.sumak-qa.svc.cluster.local:9090")
        self.assertEqual(env["BFF_ADMIN_WORKS_GRPC_TARGET"], "dns:///works-svc-headless.sumak-qa.svc.cluster.local:9090")

    # -- media-svc (SCRUM-374)
    def test_media_svc_is_a_registered_qa_component(self):
        self.assertIn("media-svc", deploy.SERVICES)
        self.assertEqual(deploy.SERVICE_KEY["media-svc"], "media")
        self.assertEqual(deploy.DATABASE["media"], "sumak_media")

    def test_media_svc_config_relay_on_expiry_off_no_bucket_and_runtime_secret(self):
        make_repo(self.root)
        fake = Fake(present={"deployment/keycloak", "deployment/kafka", "secret/grpc-service-tokens"})
        run(self.root, fake, only="media-svc")
        data = self._manifests(fake, "ConfigMap", "media-svc-env")[0]["data"]
        self.assertEqual(data["MEDIA_DB_URL"], "jdbc:postgresql://db.rds:5432/sumak_media?sslmode=require")
        self.assertEqual(data["MEDIA_IDENTITY_GRPC_TARGET"], "identity-svc.sumak-qa.svc.cluster.local:9090")
        self.assertEqual(data["MEDIA_OUTBOX_RELAY_ENABLED"], "true")
        self.assertEqual(data["MEDIA_KAFKA_BOOTSTRAP_SERVERS"], "kafka.sumak-qa.svc.cluster.local:9092")
        self.assertEqual(data["MEDIA_S3_BUCKETS"], "PRIVATE=sumak-qa-media-111122223333-us-east-1")  # provisioned by the deploy
        for flag in ("MEDIA_EXPIRY_ENABLED", "MEDIA_S3_ENDPOINT"):
            self.assertNotIn(flag, data)
        flags = self._migration_env(fake, "media-svc")
        self.assertEqual(flags["MEDIA_OUTBOX_RELAY_ENABLED"], "false")
        self.assertEqual(flags["MEDIA_GRPC_ENABLED"], "false")
        secret = self._manifests(fake, "Secret", "media-svc-db")[0]
        self.assertEqual(secret["stringData"]["MEDIA_DB_USERNAME"], "media_runtime")


    # -- registry and voting-domain services (SCRUM-417)
    def test_voting_services_are_registered_qa_components(self):
        for comp, key, db in (("registry-svc", "registry", "sumak_registry"), ("vote-eligibility-svc", "vote_eligibility", "sumak_vote_eligibility"),
                              ("vote-ballot-svc", "ballot", "sumak_vote_ballot"), ("vote-tally-svc", "vote_tally", "sumak_vote_tally")):
            self.assertIn(comp, deploy.SERVICES)
            self.assertEqual(deploy.SERVICE_KEY[comp], key)
            self.assertEqual(deploy.DATABASE.get(key, "sumak_" + key), db)

    def test_voting_services_config_tokens_no_kafka_no_pepper(self):
        make_repo(self.root)
        fake = Fake(present={"deployment/keycloak", "deployment/kafka", "secret/grpc-service-tokens"})
        run(self.root, fake, only="registry-svc,vote-eligibility-svc,vote-ballot-svc,vote-tally-svc")
        for comp, prefix, db in (("registry-svc", "REGISTRY", "sumak_registry"), ("vote-eligibility-svc", "VOTE_ELIGIBILITY", "sumak_vote_eligibility"),
                                 ("vote-ballot-svc", "BALLOT", "sumak_vote_ballot"), ("vote-tally-svc", "VOTE_TALLY", "sumak_vote_tally")):
            data = self._manifests(fake, "ConfigMap", comp + "-env")[0]["data"]
            self.assertEqual(data[prefix + "_DB_URL"], "jdbc:postgresql://db.rds:5432/%s?sslmode=require" % db)
            self.assertFalse([k for k in data if "KAFKA" in k or "OUTBOX" in k or "OTEL" in k], comp)
            self.assertEqual("REGISTRY_PEPPER_SECRET_ID" in data, prefix == "REGISTRY")
            self.assertEqual(self._migration_env(fake, comp)[prefix + "_GRPC_ENABLED"], "false")
            secret = self._manifests(fake, "Secret", comp + "-db")[0]
            self.assertEqual(secret["stringData"][prefix + "_DB_USERNAME"], prefix.lower() + "_runtime")
        elig = self._manifests(fake, "ConfigMap", "vote-eligibility-svc-env")[0]["data"]
        self.assertEqual(elig["VOTE_ELIGIBILITY_BALLOT_GRPC_TARGET"], "vote-ballot-svc.sumak-qa.svc.cluster.local:9090")

    def test_registry_pepper_id_is_injected_without_the_value(self):
        make_repo(self.root)
        fake = Fake(present={"deployment/keycloak", "secret/grpc-service-tokens"})
        run(self.root, fake, only="registry-svc")
        data = self._manifests(fake, "ConfigMap", "registry-svc-env")[0]["data"]
        self.assertEqual(data["REGISTRY_PEPPER_SECRET_ID"], "sumak/qa/registry/pepper")
        self.assertEqual(data["REGISTRY_PEPPER_REGION"], "us-east-1")
        self.assertFalse([v for v in data.values() if "pepper\"" in v])

    def test_voting_service_tokens_are_generated_in_the_cluster(self):
        make_repo(self.root)
        fake = Fake()
        run(self.root, fake, only="grpc-headless")
        text = " ".join(s or "" for _a, s, _e in fake.calls)
        for key in deploy.VOTE_TOKEN_KEYS:
            self.assertIn(key, text)


    # -- engagement-svc and QA synthetic seeds (SCRUM-445)
    def test_engagement_svc_is_registered_and_wired_like_its_siblings(self):
        self.assertIn("engagement-svc", deploy.SERVICES)
        self.assertEqual(deploy.SERVICE_KEY["engagement-svc"], "engagement")
        make_repo(self.root)
        fake = Fake(present={"deployment/keycloak", "deployment/kafka", "secret/grpc-service-tokens"})
        run(self.root, fake, only="engagement-svc,bff-admin")
        data = self._manifests(fake, "ConfigMap", "engagement-svc-env")[0]["data"]
        self.assertEqual(data["ENGAGEMENT_DB_URL"], "jdbc:postgresql://db.rds:5432/sumak_engagement?sslmode=require")
        self.assertFalse([k for k in data if "KAFKA" in k or "OUTBOX" in k])
        flags = self._migration_env(fake, "engagement-svc")
        self.assertEqual(flags["ENGAGEMENT_GRPC_ENABLED"], "false")
        self.assertEqual(flags["ENGAGEMENT_FLYWAY_LOCATIONS"], "classpath:db/migration,classpath:db/seed")
        env = self._manifests(fake, "ConfigMap", "bff-admin-env")[0]["data"]
        self.assertEqual(env["BFF_ADMIN_ENGAGEMENT_GRPC_TARGET"], "dns:///engagement-svc-headless.sumak-qa.svc.cluster.local:9090")
        self.assertEqual(env["BFF_ADMIN_VOTING_GRPC_TARGET"], "dns:///vote-eligibility-svc-headless.sumak-qa.svc.cluster.local:9090")
        tokens = self._manifests(fake, "Secret", "bff-admin-secrets")[0]["data"]
        self.assertEqual(tokens["BFF_ADMIN_ENGAGEMENT_GRPC_SERVICE_TOKEN"], "ZW5n")
        self.assertIn("BFF_ADMIN_VOTING_GRPC_SERVICE_TOKEN", tokens)

    def test_qa_seeds_synthetic_content_by_default_and_can_opt_out(self):
        for key, comp in (("WORKS", "works-svc"), ("BUDGET", "budget-svc"), ("VOTE_ELIGIBILITY", "vote-eligibility-svc"),
                          ("ENGAGEMENT", "engagement-svc"), ("GEO", "geo-svc")):
            make_repo(self.root)
            fake = Fake(present={"deployment/keycloak", "secret/grpc-service-tokens"})
            run(self.root, fake, only=comp)
            self.assertEqual(self._migration_env(fake, comp)[key + "_FLYWAY_LOCATIONS"], "classpath:db/migration,classpath:db/seed")
            fake = Fake(present={"deployment/keycloak", "secret/grpc-service-tokens"})
            run(self.root, fake, only=comp, settings={deploy.QA_SEED_SETTING: "false"})
            self.assertNotIn(key + "_FLYWAY_LOCATIONS", self._migration_env(fake, comp))


if __name__ == "__main__":
    unittest.main()
