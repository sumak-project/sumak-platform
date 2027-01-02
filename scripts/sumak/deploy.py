#!/usr/bin/env python3
"""`sumak deploy <env>` (SCRUM-290): whole application rollout from .sumak/digests-<env>.json; stdlib only.

Ports scripts/qa/deploy_qa_platform.sh, deploy_qa_service.sh and deploy_qa_edge.sh to Python, parameterised by
environment (namespace sumak-<env>, ECR registry <account>.dkr.ecr.us-east-1.amazonaws.com/sumak/<env>/<name>,
config/<env>, infra/k8s/<env>). Order: platform (kafka, rabbitmq, keycloak, grpc-headless, realm, in-cluster generated
secrets, keycloak events user) -> services (identity-svc, config-svc, citizen-profile-svc, notification-svc,
incident-svc, geo-svc, works-svc, budget-svc, media-svc, registry-svc, vote-ballot-svc, vote-eligibility-svc, vote-tally-svc: secrets from Secrets Manager, ConfigMap, migration Job, chart) -> edge (bff-admin, api-gateway with its self-signed TLS secret).

Rules: images are always <registry>/<name>@sha256:<64 hex> from the digests file (a missing or malformed digest, a
missing per-environment file or an unusable optional input aborts BEFORE any AWS or cluster change); every step waits
for readiness (job wait, helm --wait, rollout status) unless --skip-wait and the first failure stops the run naming the
component; re-runs are idempotent; secrets travel only through stdin (kubectl apply/patch -f/--patch-file /dev/stdin),
never through argv, logs or disk. Kubernetes is reached through the SSM tunnel and kubeconfig of access.py.
"""
from __future__ import annotations

import base64
import json
import logging
import os
import re
import secrets as _secrets
from typing import Callable, Dict, List, Mapping, NamedTuple, Optional, Sequence, Tuple

import access
from broker_storage import volume_handle
from access import AccessError, Result, _log
from db_bootstrap import secret_name
from images import ImagesError, release_names

DIGEST_VALUE_RE = re.compile(r"^sha256:[0-9a-f]{64}$")
PLATFORM = ("kafka", "rabbitmq", "keycloak", "grpc-headless")
GAD_REFERENCE_KEY = "SUMAK_IDENTITY_GAD_REFERENCE_KEY"
SERVICES = ("identity-svc", "config-svc", "citizen-profile-svc", "notification-svc", "incident-svc", "geo-svc", "works-svc", "budget-svc", "media-svc",
            "registry-svc", "vote-ballot-svc", "vote-eligibility-svc", "vote-tally-svc", "engagement-svc")
EDGE = ("bff-admin", "api-gateway")
ALL_COMPONENTS = PLATFORM + SERVICES + EDGE
NEEDS_DIGEST = tuple(c for c in ALL_COMPONENTS if c != "grpc-headless")
SERVICE_KEY = {"identity-svc": "identity", "config-svc": "config", "citizen-profile-svc": "citizen",
               "notification-svc": "notification", "incident-svc": "incident", "geo-svc": "geo", "works-svc": "works",
               "budget-svc": "budget", "media-svc": "media", "registry-svc": "registry",
               "vote-eligibility-svc": "vote_eligibility", "vote-ballot-svc": "ballot", "vote-tally-svc": "vote_tally", "engagement-svc": "engagement"}
DATABASE = {"incident": "sumak_incident_write", "works": "sumak_works_write",
            "budget": "sumak_budget_write", "media": "sumak_media",
            "ballot": "sumak_vote_ballot"}  # every other service: sumak_<key>
# Voting-domain services (SCRUM-417): no Kafka relay or consumer exists yet, so no broker settings are written for them.
NO_KAFKA = ("registry", "vote_eligibility", "ballot", "vote_tally", "engagement")
# Service credentials generated in the cluster for the voting-domain gRPC servers (QA only, none is deployed to PROD).
VOTE_TOKEN_KEYS = ("REGISTRY_GRPC_SERVICE_TOKEN", "REGISTRY_IMPORT_SERVICE_TOKEN", "VOTE_ELIGIBILITY_GRPC_SERVICE_TOKEN",
                   "BALLOT_GRPC_SERVICE_TOKEN", "VOTE_TALLY_GRPC_SERVICE_TOKEN", "ENGAGEMENT_GRPC_SERVICE_TOKEN")
# Services behind bff-admin whose gRPC token is generated in the cluster (none of them is deployed to PROD).
CITIZEN_FLOW = (("INCIDENT", "incident-svc"), ("GEO", "geo-svc"))
BUDGET_WORKS = (("BUDGET", "budget-svc"), ("WORKS", "works-svc"), ("MEDIA", "media-svc"))
# Opt-in synthetic parishes (QA only): invented boundaries, without them every reported incident is rejected.
GEO_SEED_SETTING = "SUMAK_GEO_SYNTHETIC_SEED"
# QA only: services whose opt-in synthetic Flyway location (classpath:db/seed) is enabled by default so QA comes up with
# content (user decision 2026-12-31). SUMAK_QA_SYNTHETIC_SEED=false turns it off; PROD never seeds.
QA_SEED_SETTING = "SUMAK_QA_SYNTHETIC_SEED"
QA_SEEDED = ("geo", "works", "budget", "vote_eligibility", "engagement")
# bff-admin: services that authenticate bff-admin with a service token (prefix, service, key in grpc-service-tokens)
BFF_TOKEN_SERVICES = (("VOTING", "vote-eligibility-svc", "VOTE_ELIGIBILITY_GRPC_SERVICE_TOKEN"),
                      ("ENGAGEMENT", "engagement-svc", "ENGAGEMENT_GRPC_SERVICE_TOKEN"))
NOTIFY_COMPONENTS = ("config-svc", "notification-svc", "api-gateway")
CHART = os.path.join("infra", "helm", "service")
STUCK_RELEASE = "another operation (install/upgrade/rollback) is in progress"
GRPC_TOKEN_SECRET = "grpc-service-tokens"
KEYCLOAK_SECRET = "keycloak-secrets"
# "Connect with Telegram" inbound path: internal NLB of the n8n root -> this NodePort -> notification-svc listener.
# The NodePort must match `node_port` of infra/modules/n8n-link-path.
TELEGRAM_LINK_PORT = 8081
TELEGRAM_LINK_NODE_PORT = 30481
# Public Firebase web identifiers: SUMAK_FIREBASE_<NAME> (as in apps/admin-web) -> GATEWAY_FIREBASE_<NAME>.
FIREBASE_NAMES = ("API_KEY", "AUTH_DOMAIN", "PROJECT_ID", "MESSAGING_SENDER_ID", "APP_ID", "VAPID_KEY")
# FCM service account: the operator gives a file path; it only travels through kubectl's stdin.
FCM_FILE_SETTING = "NOTIFICATION_FCM_CREDENTIAL_HOST_FILE"
FCM_SECRET = "notification-fcm"
FCM_MOUNT = "/etc/sumak/fcm"


class DeployError(Exception):
    """Fatal deploy error (message names the component whenever one is involved)."""


def digests_path(repo_root: str, environment: str) -> str:
    return os.path.join(repo_root, ".sumak", "digests-" + environment + ".json")


def namespace_for(environment: str) -> str:
    return "sumak-" + environment


def registry_for(account_id: str, environment: str) -> str:
    return account_id + ".dkr.ecr.us-east-1.amazonaws.com/sumak/" + environment


def select_components(only: Optional[str], environment: str = "qa") -> List[str]:
    try:
        allowed = release_names(environment)
    except ImagesError as exc:
        raise DeployError(str(exc)) from exc
    components = [c for c in ALL_COMPONENTS if c == "grpc-headless" or c in allowed]
    if not only:
        return components
    wanted = [n.strip() for n in only.split(",") if n.strip()]
    unknown = [n for n in wanted if n not in components]
    if unknown or not wanted:
        raise DeployError("unknown component(s): " + ", ".join(unknown or ["<none>"]) + " (known: " + ", ".join(components) + ")")
    return [c for c in components if c in wanted]


def required_files(environment: str, components: Sequence[str]) -> List[str]:
    """Repo-relative files each selected component needs for this environment."""
    k8s = os.path.join("infra", "k8s", environment)
    cfg = os.path.join("config", environment)
    files: List[str] = []
    for c in components:
        if c in ("kafka", "rabbitmq", "keycloak", "grpc-headless"):
            files.append(os.path.join(k8s, c + ".yaml"))
            if c == "keycloak":
                files.append(os.path.join(k8s, "sumak-" + environment + "-realm.json"))
        else:
            files.append(os.path.join(cfg, c + "-values.yaml"))
    return files


def check_files(repo_root: str, environment: str, components: Sequence[str]) -> None:
    missing = [f for f in required_files(environment, components) if not os.path.isfile(os.path.join(repo_root, f))]
    if not os.path.isfile(os.path.join(repo_root, CHART, "Chart.yaml")):
        missing.append(os.path.join(CHART, "Chart.yaml"))
    if missing:
        _log(logging.ERROR, "deploy", "required files missing", environment=environment, error_code="files_missing",
             missing=len(missing))
        raise DeployError("cannot deploy " + environment + ": required file(s) missing (no AWS or cluster call was made):\n  "
                          + "\n  ".join(missing))


def load_digests(repo_root: str, environment: str, components: Sequence[str]) -> Dict[str, str]:
    path = digests_path(repo_root, environment)
    rel = os.path.relpath(path, repo_root)
    try:
        with open(path, "r", encoding="utf-8") as fh:
            data = json.load(fh)
    except OSError:
        raise DeployError("digest file " + rel + " not found; run ./sumak images " + environment + " first")
    except ValueError:
        raise DeployError("digest file " + rel + " is not valid JSON")
    if not isinstance(data, dict):
        raise DeployError("digest file " + rel + " must be a JSON object {name: sha256}")
    digests: Dict[str, str] = {}
    for c in components:
        if c not in NEEDS_DIGEST:
            continue
        value = data.get(c)
        if not isinstance(value, str) or not value:
            raise DeployError("missing digest for " + c + " in " + rel + "; run ./sumak images " + environment + " --only " + c)
        if not DIGEST_VALUE_RE.match(value):
            raise DeployError("malformed digest for " + c + " in " + rel + " (expected sha256:<64 lowercase hex>)")
        digests[c] = value
    return digests


def firebase_settings(settings: Mapping[str, str], components: Sequence[str]) -> Dict[str, str]:
    """Gateway Firebase variables; {} when none is set, an error when only some are."""
    if "api-gateway" not in components:
        return {}
    found = {n: settings.get("SUMAK_FIREBASE_" + n, "").strip() for n in FIREBASE_NAMES}
    missing = ["SUMAK_FIREBASE_" + n for n, v in found.items() if not v]
    if len(missing) == len(FIREBASE_NAMES):
        return {}
    if missing:
        raise DeployError("incomplete Firebase web configuration, missing: " + ", ".join(missing))
    return {"GATEWAY_FIREBASE_" + n: v for n, v in found.items()}


def fcm_credential(settings: Mapping[str, str], components: Sequence[str]) -> str:
    """Content of the service-account file, or "" when not given. Never echoes the path content."""
    path = settings.get(FCM_FILE_SETTING, "")
    if "notification-svc" not in components or not path:
        return ""
    try:
        with open(path, "r", encoding="utf-8") as fh:
            text = fh.read()
        account = json.loads(text)
        valid = account.get("type") == "service_account" and bool(account.get("private_key"))
    except (OSError, ValueError, AttributeError):
        valid = False
    if not valid:
        _log(logging.ERROR, "deploy", "FCM credential file unusable", error_code="fcm_credential_invalid")
        raise DeployError(FCM_FILE_SETTING + " must point to a readable Firebase service-account JSON file")
    return text


class Notify(NamedTuple):
    url: str          # sensitive
    profile: str
    account_id: str


def notify_settings(settings: Mapping[str, str], components: Sequence[str]) -> Optional[Notify]:
    """NOTIFY_WEBHOOK_URL (+ NOTIFY_AWS_PROFILE, NOTIFY_AWS_ACCOUNT_ID) enable the n8n sender; absent -> skipped."""
    if not any(c in NOTIFY_COMPONENTS for c in components):
        return None
    url = settings.get("NOTIFY_WEBHOOK_URL", "")
    if not url:
        _log(logging.INFO, "deploy", "NOTIFY_WEBHOOK_URL not set; n8n notification sender skipped")
        return None
    if not url.startswith("https://"):
        raise DeployError("NOTIFY_WEBHOOK_URL must be HTTPS")
    account = settings.get("NOTIFY_AWS_ACCOUNT_ID", "")
    if not re.match(r"^[0-9]{12}$", account):
        raise DeployError("NOTIFY_AWS_ACCOUNT_ID (12 digits, the account holding the n8n SSM parameters) is required with NOTIFY_WEBHOOK_URL")
    return Notify(url, settings.get("NOTIFY_AWS_PROFILE", "sumak-dev-integration"), account)


def n8n_webhook_url(dep_run, environment, account_id: str, env: Dict[str, str]) -> str:
    """`webhook_url` output of this environment's n8n Terraform root, read from its remote state."""
    source = "s3://" + environment.state_bucket(account_id) + "/" + environment.state_key_for("n8n")
    hint = ("the n8n root of " + environment.name + " is not applied (no webhook_url in " + source + "); run: ./sumak apply "
            + environment.name)
    res = dep_run("n8n", ["aws", "--profile", environment.aws_profile, "--region", access.REGION, "s3", "cp", source, "-"],
                  env, None, False, "read n8n state")
    try:
        url = json.loads(res.stdout)["outputs"]["webhook_url"]["value"] if res.returncode == 0 else ""
    except (ValueError, KeyError, TypeError):
        url = ""
    if not isinstance(url, str) or not url:
        _log(logging.ERROR, "deploy", "n8n webhook output not found", error_code="n8n_not_applied")
        raise DeployError(hint)
    return url


# ---------------------------------------------------------------- manifests (built in Python, applied through stdin)

def _meta(name: str, namespace: str) -> dict:
    return {"name": name, "namespace": namespace}


def configmap(name: str, namespace: str, data: Mapping[str, str]) -> dict:
    return {"apiVersion": "v1", "kind": "ConfigMap", "metadata": _meta(name, namespace), "data": dict(data)}


def secret(name: str, namespace: str, string_data: Optional[Mapping[str, str]] = None,
           data: Optional[Mapping[str, str]] = None, type_: str = "Opaque") -> dict:
    m = {"apiVersion": "v1", "kind": "Secret", "metadata": _meta(name, namespace), "type": type_}
    if string_data:
        m["stringData"] = dict(string_data)
    if data:
        m["data"] = dict(data)
    return m


def telegram_link_service(namespace: str) -> dict:
    """NodePort of the signed link listener; only the internal load balancer's security group may reach it."""
    return {"apiVersion": "v1", "kind": "Service", "metadata": _meta("notification-svc-link", namespace),
            "spec": {"type": "NodePort", "selector": {"app.kubernetes.io/instance": "notification-svc"},
                     "ports": [{"name": "link", "protocol": "TCP", "port": TELEGRAM_LINK_PORT,
                                "targetPort": TELEGRAM_LINK_PORT, "nodePort": TELEGRAM_LINK_NODE_PORT}]}}


def b64(text: str) -> str:
    return base64.b64encode(text.encode("utf-8")).decode("ascii")


_SECURITY = {"allowPrivilegeEscalation": False, "readOnlyRootFilesystem": True, "capabilities": {"drop": ["ALL"]}}
_TMP = {"volumeMounts": [{"name": "tmp", "mountPath": "/tmp"}]}
_TMP_VOLUME = [{"name": "tmp", "emptyDir": {"sizeLimit": "64Mi"}}]


def migration_job(name: str, namespace: str, image: str, release: str, env_list: List[dict]) -> dict:
    container = {
        "name": "migration", "image": image,
        "securityContext": dict(_SECURITY, runAsUser=10001),
        "envFrom": [{"configMapRef": {"name": release + "-env"}}, {"secretRef": {"name": release + "-db"}},
                    {"secretRef": {"name": release + "-db-migration"}}],
        "env": env_list, **_TMP,
        "resources": {"requests": {"cpu": "100m", "memory": "384Mi"}, "limits": {"cpu": "1", "memory": "768Mi"}},
    }
    return {"apiVersion": "batch/v1", "kind": "Job", "metadata": _meta(name, namespace),
            "spec": {"backoffLimit": 0, "activeDeadlineSeconds": 300,
                     "template": {"spec": {"restartPolicy": "Never", "automountServiceAccountToken": False,
                                           "securityContext": {"runAsNonRoot": True, "seccompProfile": {"type": "RuntimeDefault"}},
                                           "containers": [container], "volumes": _TMP_VOLUME}}}}


EVENTS_SCRIPT = """set -e
K=/opt/keycloak/bin/kcadm.sh
export HOME=/tmp
$K config credentials --server http://keycloak.__NS__.svc.cluster.local:8080 --realm master \\
  --user "$KC_BOOTSTRAP_ADMIN_USERNAME" --password "$KC_BOOTSTRAP_ADMIN_PASSWORD"
$K create users -r master -s username=notification-events -s enabled=true 2>/dev/null || true
$K set-password -r master --username notification-events --new-password "$NOTIFICATION_KEYCLOAK_USER_PASSWORD"
$K add-roles -r master --uusername notification-events --cclientid __CLIENT__ \\
  --rolename view-events --rolename view-users
echo "keycloak events user ready"
"""


def events_job(namespace: str, image: str, realm_client: str) -> dict:
    container = {
        "name": "events-init", "image": image, "command": ["/bin/bash", "-c"],
        "args": [EVENTS_SCRIPT.replace("__NS__", namespace).replace("__CLIENT__", realm_client)],
        "envFrom": [{"secretRef": {"name": KEYCLOAK_SECRET}}], "securityContext": dict(_SECURITY), **_TMP,
        "resources": {"requests": {"cpu": "100m", "memory": "256Mi"}, "limits": {"cpu": "1", "memory": "512Mi"}},
    }
    return {"apiVersion": "batch/v1", "kind": "Job", "metadata": _meta("keycloak-events-init", namespace),
            "spec": {"backoffLimit": 2, "activeDeadlineSeconds": 300,
                     "template": {"spec": {"restartPolicy": "Never", "automountServiceAccountToken": False,
                                           "securityContext": {"runAsNonRoot": True, "runAsUser": 10001,
                                                               "seccompProfile": {"type": "RuntimeDefault"}},
                                           "containers": [container], "volumes": _TMP_VOLUME}}}}


_PEM_KEY = re.compile(r"-----BEGIN [A-Z ]*PRIVATE KEY-----.*?-----END [A-Z ]*PRIVATE KEY-----\n?", re.S)
_PEM_CERT = re.compile(r"-----BEGIN CERTIFICATE-----.*?-----END CERTIFICATE-----\n?", re.S)


def session_flow_job(namespace: str, image: str, realm: str, client: str, script: str) -> dict:
    """SCRUM-313: one admin session per administrator (apply-flow.sh) plus the SUMAK login theme. Idempotent."""
    theme = ('\n"$K" update "realms/$SESSION_REALM" -s loginTheme=sumak -s internationalizationEnabled=true '
             '-s \'supportedLocales=["es"]\' -s defaultLocale=es\n')
    url = "http://keycloak." + namespace + ".svc.cluster.local:8080"
    container = {
        "name": "session-flow", "image": image, "command": ["/bin/bash", "-c"],
        "args": ['export HOME=/tmp\nexport KC_ADMIN_USER="$KC_BOOTSTRAP_ADMIN_USERNAME" '
                 'KC_ADMIN_PASSWORD="$KC_BOOTSTRAP_ADMIN_PASSWORD"\nK=/opt/keycloak/bin/kcadm.sh\n' + script + theme],
        "env": [{"name": "KEYCLOAK_URL", "value": url}, {"name": "SESSION_REALM", "value": realm},
                {"name": "SESSION_PROTECTED_CLIENT_ID", "value": client}],
        "envFrom": [{"secretRef": {"name": KEYCLOAK_SECRET}}], "securityContext": dict(_SECURITY), **_TMP,
        "resources": {"requests": {"cpu": "100m", "memory": "256Mi"}, "limits": {"cpu": "1", "memory": "512Mi"}},
    }
    return {"apiVersion": "batch/v1", "kind": "Job", "metadata": _meta("keycloak-session-flow", namespace),
            "spec": {"backoffLimit": 2, "activeDeadlineSeconds": 300,
                     "template": {"spec": {"restartPolicy": "Never", "automountServiceAccountToken": False,
                                           "securityContext": {"runAsNonRoot": True, "runAsUser": 10001,
                                                               "seccompProfile": {"type": "RuntimeDefault"}},
                                           "containers": [container], "volumes": _TMP_VOLUME}}}}


# ---------------------------------------------------------------- deployer

class Deployer:
    def __init__(self, environment, account_id: str, env: Dict[str, str], repo_root: str, runner,
                 digests: Dict[str, str], notify: Optional[Notify], skip_wait: bool, emit: Callable[[str], None],
                 settings: Optional[Mapping[str, str]] = None):
        self.settings = os.environ if settings is None else settings
        self.firebase: Dict[str, str] = {}
        self.fcm = ""
        self.environment, self.account_id, self.repo_root = environment, account_id, repo_root
        self.name = environment.name
        self.profile = environment.aws_profile
        self.ns = namespace_for(self.name)
        self.domain = self.ns + ".svc.cluster.local"
        self.registry = registry_for(account_id, self.name)
        self.runner, self.digests, self.notify, self.skip_wait, self.emit = runner, digests, notify, skip_wait, emit
        self.env = env            # AWS environment of the temporary profile
        self.kenv = dict(env)     # + KUBECONFIG once the tunnel is up
        self.leaked: List[str] = []
        self.realm = "sumak-" + self.name
        self.keycloak_url = "http://keycloak." + self.domain + ":8080"
        self.realm_url = self.keycloak_url + "/realms/" + self.realm
        self.jwks = self.realm_url + "/protocol/openid-connect/certs"
        self.web_origin = env.get("SUMAK_QA_WEB_ORIGIN", "") if self.name == "qa" else ""
        if self.web_origin and not access.valid_qa_origin(self.web_origin):
            raise DeployError("Invalid SUMAK_QA_WEB_ORIGIN: expected an HTTPS origin without path")
        self.issuer = (self.web_origin or self.keycloak_url) + "/realms/" + self.realm

    # -- low level
    def image(self, name: str) -> str:
        return self.registry + "/" + name + "@" + self.digests[name]

    def redact(self, text: str) -> str:
        for s in self.leaked:
            if s:
                text = text.replace(s, "[REDACTED]")
        return text

    def _run(self, component: str, argv: List[str], env: Dict[str, str], stdin: Optional[str], check: bool, what: str) -> Result:
        try:
            res = self.runner(argv, dict(env), stdin)
        except Exception:
            raise DeployError(component + ": failed to execute " + argv[0] + " (" + what + ")")
        if check and res.returncode != 0:
            _log(logging.ERROR, "deploy", what + " failed", component=component, error_code="command_failed", status=res.returncode)
            raise DeployError(component + ": " + what + " failed (status " + str(res.returncode) + "): "
                              + self.redact((res.stderr or "").strip()[-300:]))
        return res

    def kube(self, component: str, args: List[str], stdin: Optional[str] = None, check: bool = True) -> Result:
        return self._run(component, ["kubectl", *args], self.kenv, stdin, check, "kubectl " + args[0])

    def apply(self, component: str, manifest: dict, server_side: bool = False) -> None:
        args = ["apply"] + (["--server-side", "--force-conflicts"] if server_side else []) + ["-f", "-"]
        self.kube(component, args, json.dumps(manifest))

    def apply_text(self, component: str, text: str) -> None:
        self.kube(component, ["apply", "-f", "-"], text)

    def patch_secret(self, component: str, name: str, patch: dict) -> None:
        self.kube(component, ["patch", "secret", name, "--namespace", self.ns, "--patch-file", "/dev/stdin"], json.dumps(patch))

    def exists(self, kind: str, name: str) -> bool:
        return self.kube("probe", ["get", kind, name, "--namespace", self.ns], check=False).returncode == 0

    def ensure_media_bucket(self, component: str) -> str:
        """Private, encrypted media bucket (sumak-<env>-media-<account>-<region>) readable/writable by the EKS node role.

        Idempotent and best effort: a failure only logs a warning (media-svc then refuses storage calls, as before).
        The node role is found by name (IAM role edits are blocked in Learner Lab, so access is a bucket policy).
        """
        bucket = "sumak-" + self.name + "-media-" + self.account_id + "-" + access.REGION
        try:
            if self._run(component, ["aws", "--profile", self.profile, "--region", access.REGION, "s3api", "head-bucket", "--bucket", bucket],
                         self.env, None, False, "s3 head-bucket").returncode != 0:
                self.aws(component, ["s3api", "create-bucket", "--bucket", bucket], what="s3 create-bucket")
            self.aws(component, ["s3api", "put-public-access-block", "--bucket", bucket, "--public-access-block-configuration",
                                 "BlockPublicAcls=true,IgnorePublicAcls=true,BlockPublicPolicy=true,RestrictPublicBuckets=true"])
            self.aws(component, ["s3api", "put-bucket-encryption", "--bucket", bucket, "--server-side-encryption-configuration",
                                 '{"Rules":[{"ApplyServerSideEncryptionByDefault":{"SSEAlgorithm":"AES256"}}]}'])
            role = self.aws(component, ["iam", "list-roles", "--query", "Roles[?contains(RoleName,'NodeRole')].Arn | [0]",
                                        "--output", "text"]).strip()
            arn = "arn:aws:s3:::" + bucket
            statements = [{"Sid": "DenyInsecure", "Effect": "Deny", "Principal": "*", "Action": "s3:*",
                           "Resource": [arn, arn + "/*"], "Condition": {"Bool": {"aws:SecureTransport": "false"}}}]
            if role.startswith("arn:"):
                statements[:0] = [
                    {"Sid": "NodeRoleObjects", "Effect": "Allow", "Principal": {"AWS": role},
                     "Action": ["s3:PutObject", "s3:GetObject", "s3:AbortMultipartUpload", "s3:DeleteObject"], "Resource": arn + "/*"},
                    {"Sid": "NodeRoleList", "Effect": "Allow", "Principal": {"AWS": role},
                     "Action": ["s3:ListBucket", "s3:GetBucketLocation"], "Resource": arn}]
            self.aws(component, ["s3api", "put-bucket-policy", "--bucket", bucket, "--policy",
                                 json.dumps({"Version": "2012-10-17", "Statement": statements})])
            return bucket
        except Exception as exc:  # noqa: BLE001 - never block the deploy on optional media storage
            _log(logging.WARNING, "deploy_service", "media bucket not provisioned", component=component,
                 error_code="media_bucket", error=type(exc).__name__)
            return ""

    def aws(self, component: str, args: List[str], profile: Optional[str] = None, what: str = "aws") -> str:
        argv = ["aws", "--profile", profile or self.profile, "--region", access.REGION, *args]
        return self._run(component, argv, self.env, None, True, what).stdout

    def secret_value(self, component: str, secret_id: str) -> str:
        out = self.aws(component, ["secretsmanager", "get-secret-value", "--secret-id", secret_id, "--query", "SecretString",
                                   "--output", "text"], what="secretsmanager get-secret-value").rstrip("\n")
        if not out:
            raise DeployError(component + ": empty credential in Secrets Manager (was db-bootstrap run?)")
        self.leaked.append(out)
        return out

    def wait_rollout(self, component: str, timeout: str = "5m") -> None:
        if self.skip_wait:
            _log(logging.INFO, "deploy", "rollout wait skipped (--skip-wait)", component=component)
            return
        self.kube(component, ["rollout", "status", "deployment/" + component, "--namespace", self.ns, "--timeout=" + timeout])

    def wait_job(self, component: str, job: str, timeout_s: int, tail: int) -> None:
        res = self.kube(component, ["wait", "--namespace", self.ns, "--for=condition=complete", "job/" + job,
                                    "--timeout=" + str(timeout_s) + "s"], check=False)
        if res.returncode != 0:
            logs = self.kube(component, ["logs", "--namespace", self.ns, "job/" + job, "--tail=" + str(tail)], check=False)
            self.emit(self.redact(logs.stdout + logs.stderr))
            _log(logging.ERROR, "deploy", "job did not complete", component=component, job=job, error_code="job_failed")
            raise DeployError(component + ": job " + job + " did not complete within " + str(timeout_s) + "s")

    def ensure_namespace(self) -> None:
        self.apply("namespace", {"apiVersion": "v1", "kind": "Namespace", "metadata": {"name": self.ns}})

    def ensure_secret(self, component: str, name: str, entries: Sequence[str]) -> None:
        """Create the Secret and add only missing keys (KEY random 48 hex, or KEY=literal): never rotates."""
        res = self.kube(component, ["get", "secret", name, "--namespace", self.ns, "-o", "json"], check=False)
        existing: List[str] = []
        if res.returncode == 0:
            try:
                existing = list((json.loads(res.stdout).get("data") or {}).keys())
            except ValueError:
                raise DeployError(component + ": unreadable secret " + name)
        else:
            self.kube(component, ["create", "secret", "generic", name, "--namespace", self.ns])
            _log(logging.INFO, "deploy", "secret created", component=component, secret=name)
        add: Dict[str, str] = {}
        for entry in entries:
            key, sep, value = entry.partition("=")
            if key in existing:
                continue
            add[key] = value if sep else _secrets.token_hex(24)
            if not sep:
                self.leaked.append(add[key])
        if add:
            self.patch_secret(component, name, {"stringData": add})
            _log(logging.INFO, "deploy", "secret keys added", component=component, secret=name, keys=",".join(sorted(add)))

    def copy_keys(self, component: str, target: str, specs: Sequence[Tuple[str, str, str]]) -> None:
        """Copy keys between Secrets of this cluster (source secret, source key, destination key), base64 as stored."""
        for source, skey, dkey in specs:
            res = self.kube(component, ["get", "secret", source, "--namespace", self.ns, "-o", "json"], check=False)
            if res.returncode != 0:
                raise DeployError(component + ": secret " + source + " not found in " + self.ns + "; deploy the platform first")
            try:
                value = (json.loads(res.stdout).get("data") or {})[skey]
            except (ValueError, KeyError):
                raise DeployError(component + ": key " + skey + " missing in secret " + source)
            self.patch_secret(component, target, {"data": {dkey: value}})

    def webhook_values(self, component: str) -> Dict[str, str]:
        assert self.notify
        out: Dict[str, str] = {"url": self.notify.url}
        self.leaked.append(self.notify.url)
        for key, param in (("credential", "webhook-credential"), ("hmac", "webhook-hmac-key")):
            val = self.aws(component, ["ssm", "get-parameter", "--name", "/sumak/" + self.name + "/n8n/" + param,
                                       "--with-decryption", "--query", "Parameter.Value", "--output", "text"],
                           profile=self.notify.profile, what="ssm get-parameter").rstrip("\n")
            if not val:
                raise DeployError(component + ": empty webhook setting " + param)
            self.leaked.append(val)
            out[key] = val
        return out

    def optional_parameter(self, component: str, key: str) -> str:
        """Value of /sumak/<env>/n8n/<key>, or "" only when the parameter does not exist."""
        assert self.notify
        res = self._run(component, ["aws", "--profile", self.notify.profile, "--region", access.REGION, "ssm", "get-parameter",
                                    "--name", "/sumak/" + self.name + "/n8n/" + key, "--with-decryption",
                                    "--query", "Parameter.Value", "--output", "text"], self.env, None, False, "ssm get-parameter")
        if res.returncode == 0:
            return res.stdout.rstrip("\n")
        if "ParameterNotFound" in (res.stderr or ""):
            return ""
        _log(logging.ERROR, "deploy", "ssm get-parameter failed", component=component, error_code="command_failed",
             status=res.returncode)
        raise DeployError(component + ": cannot read the n8n parameter " + key + " (status " + str(res.returncode) + ")")

    def telegram_link(self, component: str) -> None:
        """Inbound secrets and private NodePort, only where the n8n root created the path (its URL parameter)."""
        if not self.optional_parameter(component, "telegram-link-url"):
            _log(logging.WARNING, "deploy_service", "no Telegram link path; completion stays disabled",
                 component=component, error_code="telegram_link_absent")
            self.emit("WARN " + component + ": Telegram account linking disabled (no n8n link path; run ./sumak apply "
                      + self.name + ")")
            return
        values: Dict[str, str] = {}
        for target, key in (("NOTIFICATION_TELEGRAM_INBOUND_CREDENTIAL", "telegram-link-credential"),
                            ("NOTIFICATION_TELEGRAM_INBOUND_SECRET", "telegram-link-hmac-key")):
            values[target] = self.optional_parameter(component, key)
            if not values[target] or values[target] == "__UNSET__":
                raise DeployError(component + ": n8n parameter " + key + " is missing; run ./sumak apply " + self.name)
            self.leaked.append(values[target])
        self.patch_secret(component, component + "-db", {"stringData": values})
        self.apply(component, telegram_link_service(self.ns))
        _log(logging.INFO, "deploy_service", "Telegram link path configured", component=component)

    def fcm_secret(self, component: str) -> List[str]:
        """Creates or keeps the FCM Secret and returns the helm arguments that mount it."""
        if self.fcm:
            self.leaked.append(self.fcm)
            self.apply(component, secret(FCM_SECRET, self.ns, {"credential.json": self.fcm}), server_side=True)
            _log(logging.INFO, "deploy_service", "FCM credential applied", component=component)
        elif not self.exists("secret", FCM_SECRET):
            _log(logging.WARNING, "deploy_service", "no FCM credential; push delivery stays disabled",
                 component=component, error_code="fcm_not_configured")
            self.emit("WARN " + component + ": push delivery disabled (set " + FCM_FILE_SETTING + ")")
            return []
        return ["--set-string", "secretFile.name=" + FCM_SECRET, "--set-string", "secretFile.mountPath=" + FCM_MOUNT]

    def helm(self, component: str, values_file: str, extra: Sequence[str] = ()) -> None:
        argv = ["upgrade", component, os.path.join(self.repo_root, CHART), "--install", "--namespace", self.ns,
                "--values", os.path.join(self.repo_root, "config", self.name, values_file),
                "--set-string", "image.repository=" + self.registry + "/" + component,
                "--set-string", "image.digest=" + self.digests[component], *extra]
        if self.skip_wait:
            argv += ["--cleanup-on-fail", "--history-max", "5"]
        else:
            argv += ["--atomic", "--cleanup-on-fail", "--wait", "--timeout", "10m", "--history-max", "5"]
        res = self._run(component, ["helm", *argv], self.kenv, None, False, "helm upgrade")
        if res.returncode != 0 and STUCK_RELEASE in (res.stderr or ""):
            self.recover_stuck_release(component)
            res = self._run(component, ["helm", *argv], self.kenv, None, False, "helm upgrade")
        if res.returncode != 0:
            _log(logging.ERROR, "deploy", "helm upgrade failed", component=component, error_code="command_failed", status=res.returncode)
            raise DeployError(component + ": helm upgrade failed (status " + str(res.returncode) + "): "
                              + self.redact((res.stderr or "").strip()[-300:]))

    def recover_stuck_release(self, component: str) -> None:
        """A killed `helm upgrade` leaves the release pending-*; uninstall a failed first install, else roll back."""
        _log(logging.WARNING, "deploy", "helm release is stuck; recovering", component=component, error_code="helm_release_stuck")
        hist = self._run(component, ["helm", "history", component, "--namespace", self.ns, "--output", "json"],
                         self.kenv, None, True, "helm history")
        try:
            rows = json.loads(hist.stdout or "[]")
        except ValueError:
            raise DeployError(component + ": unreadable helm history")
        deployed = [r["revision"] for r in rows if r.get("status") == "deployed"]
        if deployed:
            self._run(component, ["helm", "rollback", component, str(deployed[-1]), "--namespace", self.ns, "--wait"],
                      self.kenv, None, True, "helm rollback")
        else:
            self._run(component, ["helm", "uninstall", component, "--namespace", self.ns], self.kenv, None, True, "helm uninstall")

    def restart_and_wait(self, component: str) -> None:
        # Pods read the ConfigMap, Secrets and certificate only at start.
        self.kube(component, ["rollout", "restart", "deployment/" + component, "--namespace", self.ns])
        self.wait_rollout(component)

    # -- platform
    def platform(self, selected: Sequence[str], rds: Optional[access.RdsInfo] = None) -> None:
        names = [c for c in PLATFORM if c in selected]
        if not names:
            return
        _log(logging.INFO, "deploy_platform", "start", components=",".join(names), environment=self.name)
        self.ensure_namespace()
        keycloak_keys = ["IDENTITY_ADMIN_CLIENT_SECRET", "DEMO_USER_PASSWORD",
                         "KC_BOOTSTRAP_ADMIN_USERNAME=sumak-" + self.name + "-admin", "KC_BOOTSTRAP_ADMIN_PASSWORD"]
        grpc_keys = ["CITIZEN_GRPC_SERVICE_TOKEN"]
        if self.name != "prod":
            keycloak_keys += ["NOTIFICATION_KEYCLOAK_CLIENT_SECRET", "NOTIFICATION_KEYCLOAK_USER_PASSWORD"]
            grpc_keys += ["NOTIFICATION_GRPC_SERVICE_TOKEN", "INCIDENT_GRPC_SERVICE_TOKEN", "GEO_GRPC_SERVICE_TOKEN"]
            grpc_keys += list(VOTE_TOKEN_KEYS)
            self.ensure_secret("rabbitmq", "rabbitmq-secrets", ["RABBITMQ_DEFAULT_USER=sumak", "RABBITMQ_DEFAULT_PASS"])
        self.ensure_secret("keycloak", KEYCLOAK_SECRET, keycloak_keys)
        self.ensure_secret("grpc-headless", GRPC_TOKEN_SECRET, grpc_keys)
        k8s = os.path.join(self.repo_root, "infra", "k8s", self.name)
        if "keycloak" in names:
            if self.name == "qa":
                if rds is None:
                    raise DeployError("keycloak: QA requires the RDS endpoint")
                role = "keycloak_runtime"
                self.apply("keycloak", secret("keycloak-db", self.ns, {
                    "KC_DB_URL": f"jdbc:postgresql://{rds.host}:{rds.port}/sumak_keycloak?sslmode=require",
                    "KC_DB_USERNAME": role,
                    "KC_DB_PASSWORD": self.secret_value("keycloak", secret_name(self.name, role)),
                }), server_side=True)
            realm_file = "sumak-" + self.name + "-realm.json"
            with open(os.path.join(k8s, realm_file), "r", encoding="utf-8") as fh:
                template = fh.read()
                if "${SUMAK_QA_WEB_ORIGIN}" in template and not self.web_origin:
                    raise DeployError("Set SUMAK_QA_WEB_ORIGIN before importing the QA realm")
                rendered = template.replace("${SUMAK_QA_WEB_ORIGIN}", self.web_origin)
                self.apply("keycloak", configmap("keycloak-realm", self.ns, {realm_file: rendered}))
        for comp in ("kafka", "rabbitmq", "keycloak"):  # same apply order as the QA script
            if comp in names:
                with open(os.path.join(k8s, comp + ".yaml"), "r", encoding="utf-8") as fh:
                    text = fh.read().replace(comp.upper() + "_IMAGE", self.image(comp))
                if self.name == "qa" and comp in ("kafka", "rabbitmq") and "BROKER_VOLUME_HANDLE" in text:
                    points = self.aws(comp, ["efs", "describe-access-points", "--output", "json"])
                    try:
                        text = text.replace("BROKER_VOLUME_HANDLE", volume_handle(comp, points))
                    except ValueError as exc:
                        raise DeployError(f"{comp}: invalid QA broker storage: {exc}") from exc
                self.apply_text(comp, text)
        if "grpc-headless" in names:
            with open(os.path.join(k8s, "grpc-headless.yaml"), "r", encoding="utf-8") as fh:
                self.apply_text("grpc-headless", fh.read())
        for comp, timeout in (("kafka", "5m"), ("rabbitmq", "5m"), ("keycloak", "7m")):
            if comp in names:
                self.wait_rollout(comp, timeout)
        # Topics are not pre-created: the broker auto-creates them on first use (see the QA script comment).
        if "keycloak" in names and self.name != "prod":
            # notification-svc reads login/logout events with a master-realm user (Keycloak 26 answers 401 to
            # service-account tokens on the admin events API); the Job is idempotent.
            self.kube("keycloak", ["delete", "job", "keycloak-events-init", "--namespace", self.ns, "--ignore-not-found", "--wait"])
            self.apply("keycloak", events_job(self.ns, self.image("keycloak"), self.realm + "-realm"))
            self.wait_job("keycloak", "keycloak-events-init", 240, 40)
        if "keycloak" in names and self.name == "qa":
            flow = os.path.join(self.repo_root, "infra", "keycloak", "session-spi", "scripts", "apply-flow.sh")
            with open(flow, "r", encoding="utf-8") as fh:
                script = fh.read()
            self.kube("keycloak", ["delete", "job", "keycloak-session-flow", "--namespace", self.ns, "--ignore-not-found", "--wait"])
            self.apply("keycloak", session_flow_job(self.ns, self.image("keycloak"), self.realm, self.realm + "-web", script))
            self.wait_job("keycloak", "keycloak-session-flow", 240, 40)
        _log(logging.INFO, "deploy_platform", "done", components=",".join(names), environment=self.name)

    # -- services
    def qa_seed_enabled(self, key: str) -> bool:
        """Synthetic seed Flyway location: QA only, on by default, off with SUMAK_QA_SYNTHETIC_SEED=false."""
        if self.name != "qa" or key not in QA_SEEDED:
            return False
        if key == "geo" and self.settings.get(GEO_SEED_SETTING, "").strip().lower() == "true":
            return True
        return self.settings.get(QA_SEED_SETTING, "").strip().lower() != "false"

    def service_config(self, component: str, key: str, db_host: str, db_port: int) -> dict:
        """ConfigMap data, keys to copy from in-cluster Secrets and the migration Job setup (port of the QA script)."""
        prefix, n = key.upper(), self.name
        data: Dict[str, str] = {
            prefix + "_DB_URL": "jdbc:postgresql://" + db_host + ":" + str(db_port) + "/" + DATABASE.get(key, "sumak_" + key) + "?sslmode=require",
            "SUMAK_ENVIRONMENT": n, "SUMAK_ENV": n, "AWS_REGION": access.REGION}
        copy: List[Tuple[str, str, str]] = []
        kafka_up = self.exists("deployment", "kafka")
        flags = [("SPRING_PROFILES_ACTIVE", "migration")]
        user_key, pass_key = prefix + "_DB_MIGRATION_USERNAME", prefix + "_DB_MIGRATION_PASSWORD"
        if key == "identity":
            data["SPRING_FLYWAY_ENABLED"] = "false"  # runs without DDL rights; the migration Job owns the schema
            user_key, pass_key = "SPRING_FLYWAY_USER", "SPRING_FLYWAY_PASSWORD"
            flags = [("SPRING_FLYWAY_ENABLED", "true"), ("SPRING_FLYWAY_INIT_SQLS", "SET ROLE identity_owner"),
                     ("SPRING_MAIN_WEB_APPLICATION_TYPE", "none"), ("IDENTITY_GRPC_ENABLED", "false"),
                     ("IDENTITY_OUTBOX_RELAY_ENABLED", "false")]
        elif key == "config":
            flags += [("CONFIG_OUTBOX_RELAY_ENABLED", "false")]  # a running relay would keep the migration alive
        elif key == "citizen":
            flags += [("CITIZEN_OUTBOX_RELAY_ENABLED", "false"), ("CITIZEN_KAFKA_ENABLED", "false"), ("CITIZEN_GRPC_ENABLED", "false")]
            copy.append((GRPC_TOKEN_SECRET, "CITIZEN_GRPC_SERVICE_TOKEN", "CITIZEN_GRPC_SERVICE_TOKEN"))
            if kafka_up:
                data["CITIZEN_KAFKA_ENABLED"] = "true"
        elif key == "incident":
            # No broker address: the one-off migration process starts no consumer and no relay.
            flags += [("INCIDENT_OUTBOX_RELAY_ENABLED", "false"), ("INCIDENT_KAFKA_BOOTSTRAP_SERVERS", ""),
                      ("INCIDENT_GRPC_ENABLED", "false")]
            copy.append((GRPC_TOKEN_SECRET, "INCIDENT_GRPC_SERVICE_TOKEN", "INCIDENT_GRPC_SERVICE_TOKEN"))
        elif key == "geo":
            flags += [("GEO_OUTBOX_RELAY_ENABLED", "false"), ("GEO_KAFKA_ENABLED", "false"), ("GEO_GRPC_ENABLED", "false")]
            copy.append((GRPC_TOKEN_SECRET, "GEO_GRPC_SERVICE_TOKEN", "GEO_GRPC_SERVICE_TOKEN"))
            if kafka_up:
                data["GEO_KAFKA_ENABLED"] = "true"
        elif key == "works":
            # The one-off migration process starts no relay and no gRPC server; the runtime needs no service token
            # because callers are validated by identity-svc.
            flags += [("WORKS_OUTBOX_RELAY_ENABLED", "false"), ("WORKS_GRPC_ENABLED", "false")]
        elif key == "budget":
            # Same as works-svc. The funds-saga and read-model consumers (BUDGET_FUNDS_KAFKA_ENABLED, BUDGET_READ_*)
            # are not set here: they stay off in every environment until the user enables them.
            flags += [("BUDGET_OUTBOX_RELAY_ENABLED", "false"), ("BUDGET_GRPC_ENABLED", "false")]
        elif key == "media":
            # Same as works-svc. The expiry sweep (MEDIA_EXPIRY_ENABLED) is not set here. The S3 bucket
            # (MEDIA_S3_*) is provisioned by ensure_media_bucket when the service data is built below.
            flags += [("MEDIA_OUTBOX_RELAY_ENABLED", "false"), ("MEDIA_GRPC_ENABLED", "false")]
        elif key in NO_KAFKA:
            # Voting domain (SCRUM-417): the one-off migration starts no gRPC server. The runtime authenticates callers with
            # the service credential copied from grpc-service-tokens. registry-svc gets the pepper secret id
            # below; without that secret the key custody adapter refuses every check (PENDING, fail closed).
            flags += [(prefix + "_GRPC_ENABLED", "false")]
            copy.append((GRPC_TOKEN_SECRET, prefix + "_GRPC_SERVICE_TOKEN", prefix + "_GRPC_SERVICE_TOKEN"))
            if key == "registry":
                # Pepper secret (SCRUM-418, Terraform root postgresql). Only the id is injected, never the value; the pod reads it
                # through the HmacKeyProvider port with the node role, so KMS HMAC can replace it with no service change.
                data.update({"REGISTRY_PEPPER_SECRET_ID": "sumak/" + n + "/registry/pepper", "REGISTRY_PEPPER_REGION": access.REGION})
                copy.append((GRPC_TOKEN_SECRET, "REGISTRY_IMPORT_SERVICE_TOKEN", "REGISTRY_IMPORT_SERVICE_TOKEN"))
            if key == "vote_eligibility":
                # OpenVoteProcess calls vote-ballot-svc InstallBallotSnapshot with the ballot service credential.
                data.update({"VOTE_ELIGIBILITY_BALLOT_GRPC_TARGET": "vote-ballot-svc." + self.domain + ":9090",
                             "VOTE_ELIGIBILITY_BALLOT_ALLOW_PLAINTEXT": "true"})
                copy.append((GRPC_TOKEN_SECRET, "BALLOT_GRPC_SERVICE_TOKEN", "VOTE_ELIGIBILITY_BALLOT_SERVICE_TOKEN"))
        else:
            flags += [("NOTIFICATION_GRPC_ENABLED", "false"), ("NOTIFICATION_KAFKA_ENABLED", "false"),
                      ("NOTIFICATION_OUTBOX_RELAY_ENABLED", "false"), ("NOTIFICATION_RABBIT_CONSUMER_ENABLED", "false"),
                      ("NOTIFICATION_KEYCLOAK_BASE_URL", ""), ("NOTIFICATION_N8N_WEBHOOK_URL", "")]
            copy.append((GRPC_TOKEN_SECRET, "NOTIFICATION_GRPC_SERVICE_TOKEN", "NOTIFICATION_GRPC_SERVICE_TOKEN"))
            if self.exists("deployment", "rabbitmq"):
                data["NOTIFICATION_RABBIT_HOST"] = "rabbitmq." + self.domain
                data["NOTIFICATION_RABBIT_VHOST"] = n
                copy += [("rabbitmq-secrets", "RABBITMQ_DEFAULT_USER", "NOTIFICATION_RABBIT_USER"),
                         ("rabbitmq-secrets", "RABBITMQ_DEFAULT_PASS", "NOTIFICATION_RABBIT_PASSWORD")]
            if self.exists("secret", KEYCLOAK_SECRET):
                data.update({"NOTIFICATION_KEYCLOAK_BASE_URL": self.keycloak_url, "NOTIFICATION_KEYCLOAK_REALM": self.realm,
                             "NOTIFICATION_KEYCLOAK_CLIENT_ID": "notification-svc-events",
                             "NOTIFICATION_KEYCLOAK_ALLOW_HTTP": "true", "NOTIFICATION_KEYCLOAK_USER_NAME": "notification-events",
                             "NOTIFICATION_KEYCLOAK_USER_REALM": "master"})
                copy += [(KEYCLOAK_SECRET, "NOTIFICATION_KEYCLOAK_CLIENT_SECRET", "NOTIFICATION_KEYCLOAK_CLIENT_SECRET"),
                         (KEYCLOAK_SECRET, "NOTIFICATION_KEYCLOAK_USER_PASSWORD", "NOTIFICATION_KEYCLOAK_USER_PASSWORD")]
            # Topics carry the environment prefix; only config-svc publishes without one.
            data["NOTIFICATION_KAFKA_TOPICS"] = ",".join([n + ".sumak.identity.restricted.v1", n + ".sumak.citizen_profile.restricted.v1",
                                                          "sumak.config.configuration-rule-published.v1",
                                                          n + ".sumak.incident.incident-status-changed.v1"])
            data["NOTIFICATION_KAFKA_DLQ_TOPIC"] = n + ".sumak.notification.dlq.v1"
            data["NOTIFICATION_OUTBOX_TOPIC"] = n + ".sumak.notification.restricted.v1"
            data["NOTIFICATION_TELEGRAM_BOT_USERNAME"] = self.settings.get("NOTIFICATION_TELEGRAM_BOT_USERNAME", "")
        if self.qa_seed_enabled(key):
            # A database seeded once stays valid when a later run leaves the seed location out.
            flags.append(("SPRING_FLYWAY_IGNORE_MIGRATION_PATTERNS", "repeatable:missing,*:future"))
            flags.append((prefix + "_FLYWAY_LOCATIONS", "classpath:db/migration,classpath:db/seed"))
            _log(logging.WARNING, "deploy_service", "synthetic seed enabled", component=component,
                 error_code="synthetic_seed")
        if kafka_up and key not in NO_KAFKA:  # without the platform broker the relay and consumers stay off
            data[prefix + "_OUTBOX_RELAY_ENABLED"] = "true"
            data[prefix + "_KAFKA_BOOTSTRAP_SERVERS"] = "kafka." + self.domain + ":9092"
        elif key == "notification":
            data["NOTIFICATION_KAFKA_ENABLED"] = "false"
        if key == "budget":
            data.update({"BUDGET_IDENTITY_GRPC_TARGET": "identity-svc." + self.domain + ":9090",
                         "BUDGET_IDENTITY_GRPC_ALLOW_PLAINTEXT": "true"})
        if key == "media":
            bucket = self.ensure_media_bucket(component)
            if bucket:
                data.update({"MEDIA_S3_BUCKETS": "PRIVATE=" + bucket, "MEDIA_S3_REGION": access.REGION})
            data.update({"MEDIA_IDENTITY_GRPC_TARGET": "identity-svc." + self.domain + ":9090",
                         "MEDIA_IDENTITY_GRPC_ALLOW_PLAINTEXT": "true"})
        if key == "works":
            data.update({"WORKS_IDENTITY_GRPC_TARGET": "identity-svc." + self.domain + ":9090",
                         "WORKS_IDENTITY_GRPC_ALLOW_PLAINTEXT": "true"})
        if key == "config":
            data.update({"CONFIG_IDENTITY_GRPC_TARGET": "identity-svc." + self.domain + ":9090",
                         "CONFIG_IDENTITY_GRPC_ALLOW_PLAINTEXT": "true",
                         "CONFIG_AGE_DEMO_MIN": "1", "CONFIG_AGE_DEMO_MAX": "120"})
        oidc = key == "identity" and self.exists("secret", KEYCLOAK_SECRET)
        if oidc:
            admin = "http://keycloak." + self.domain + ":8080/admin/realms/" + self.realm
            data.update({"IDENTITY_OIDC_ISSUER": self.issuer, "IDENTITY_OIDC_AUDIENCE": "identity-svc",
                         "IDENTITY_OIDC_JWKS_URI": self.jwks, "IDENTITY_OIDC_ALLOW_HTTP_JWKS": "true",
                         "IDENTITY_OIDC_ADMIN_REALM_URL": admin,
                         "IDENTITY_OIDC_ADMIN_TOKEN_URI": self.realm_url + "/protocol/openid-connect/token",
                         "IDENTITY_OIDC_ADMIN_CLIENT_ID": "identity-svc-admin", "IDENTITY_OIDC_ADMIN_ALLOW_HTTP": "true"})
            copy.append((KEYCLOAK_SECRET, "IDENTITY_ADMIN_CLIENT_SECRET", "IDENTITY_OIDC_ADMIN_CLIENT_SECRET"))
        return {"data": data, "copy": copy, "flags": flags, "user_key": user_key, "pass_key": pass_key}

    def service(self, component: str, db_host: str, db_port: int) -> None:
        key = SERVICE_KEY[component]
        _log(logging.INFO, "deploy_service", "start", component=component, environment=self.name)
        self.ensure_namespace()
        prefix = key.upper()
        runtime_pw = self.secret_value(component, secret_name(self.name, key + "_runtime"))
        self.apply(component, secret(component + "-db", self.ns, {prefix + "_DB_USERNAME": key + "_runtime",
                                                                   prefix + "_DB_PASSWORD": runtime_pw}), server_side=True)
        cfg = self.service_config(component, key, db_host, db_port)
        webhook_keys: List[str] = []
        if self.notify and component in ("config-svc", "notification-svc"):
            if key == "config":
                cfg["data"]["SUMAK_NOTIFY_WEBHOOK_ENABLED"] = "true"
                webhook_keys = ["SUMAK_NOTIFY_WEBHOOK_URL", "SUMAK_NOTIFY_WEBHOOK_CREDENTIAL", "SUMAK_NOTIFY_WEBHOOK_HMAC_KEY"]
            else:
                webhook_keys = ["NOTIFICATION_N8N_WEBHOOK_URL", "NOTIFICATION_N8N_WEBHOOK_CREDENTIAL", "NOTIFICATION_N8N_WEBHOOK_HMAC_KEY"]
        if component == "notification-svc" and (self.fcm or self.exists("secret", FCM_SECRET)):
            cfg["data"]["NOTIFICATION_FCM_CREDENTIAL_FILE"] = FCM_MOUNT + "/credential.json"
        self.apply(component, configmap(component + "-env", self.ns, cfg["data"]))
        if webhook_keys:
            w = self.webhook_values(component)
            self.patch_secret(component, component + "-db", {"stringData": dict(zip(webhook_keys, (w["url"], w["credential"], w["hmac"])))})
            _log(logging.INFO, "deploy_service", "webhook settings applied", component=component)
        if component == "notification-svc":
            if not cfg["data"]["NOTIFICATION_TELEGRAM_BOT_USERNAME"]:
                _log(logging.WARNING, "deploy_service", "NOTIFICATION_TELEGRAM_BOT_USERNAME not set",
                     component=component, error_code="bot_not_configured")
                self.emit("WARN " + component + ": NOTIFICATION_TELEGRAM_BOT_USERNAME is not set; "
                          '"Connect with Telegram" will answer UNAVAILABLE')
            if self.notify:
                self.telegram_link(component)
        if key == "identity" and self.name == "qa":
            # Without this key identity-svc does not register the citizen registration gRPC service (INTERNAL).
            self.ensure_secret(component, component + "-db", [GAD_REFERENCE_KEY])
        self.copy_keys(component, component + "-db", cfg["copy"])
        helm_extra = self.fcm_secret(component) if component == "notification-svc" else []

        migration_pw = self.secret_value(component, secret_name(self.name, key + "_migration"))
        mig_secret = component + "-db-migration"
        self.apply(component, secret(mig_secret, self.ns, {cfg["user_key"]: key + "_migration", cfg["pass_key"]: migration_pw}),
                   server_side=True)
        job = component + "-migration"
        self.kube(component, ["delete", "job", job, "--namespace", self.ns, "--ignore-not-found", "--wait"])
        self.apply(component, migration_job(job, self.ns, self.image(component), component,
                                            [{"name": k, "value": v} for k, v in cfg["flags"]]))
        try:
            self.wait_job(component, job, 300, 80)
        finally:
            # The migration credentials are not needed after the Job finishes (or fails).
            self.kube(component, ["delete", "secret", mig_secret, "--namespace", self.ns, "--ignore-not-found"], check=False)
        self.helm(component, component + "-values.yaml", helm_extra)
        self.restart_and_wait(component)
        _log(logging.INFO, "deploy_service", "done", component=component)

    # -- edge
    def edge(self, component: str) -> None:
        _log(logging.INFO, "deploy_edge", "start", component=component, environment=self.name)
        if not self.exists("deployment", "keycloak"):
            raise DeployError(component + ": deployment keycloak not found in " + self.ns + "; deploy the platform first")
        n, extra = self.name, []
        if component == "bff-admin":
            env = {"BFF_ADMIN_OIDC_ISSUER": self.issuer, "BFF_ADMIN_OIDC_AUDIENCE": "identity-svc",
                   "BFF_ADMIN_OIDC_JWKS_URI": self.jwks, "BFF_ADMIN_OIDC_ALLOW_HTTP_JWKS": "true",
                   "BFF_ADMIN_IDENTITY_GRPC_TARGET": "dns:///identity-svc-headless." + self.domain + ":9090",
                   "BFF_ADMIN_CONFIG_GRPC_TARGET": "dns:///config-svc-headless." + self.domain + ":9090",
                   "SUMAK_ENV": n, "SUMAK_ENVIRONMENT": n, "AWS_REGION": access.REGION}
            if n != "prod":
                # budget-svc and works-svc authorize the forwarded caller token themselves: targets only, no service token.
                for prefix, service in BUDGET_WORKS:
                    env["BFF_ADMIN_" + prefix + "_GRPC_TARGET"] = "dns:///" + service + "-headless." + self.domain + ":9090"
                env["BFF_ADMIN_NOTIFICATION_GRPC_TARGET"] = "dns:///notification-svc-headless." + self.domain + ":9090"
            # gRPC service tokens are copied from the in-cluster Secret; they never reach a command line.
            if n != "prod":
                for prefix, service in CITIZEN_FLOW + tuple((p, s) for p, s, _ in BFF_TOKEN_SERVICES):
                    env["BFF_ADMIN_" + prefix + "_GRPC_TARGET"] = "dns:///" + service + "-headless." + self.domain + ":9090"
            if n != "prod" and self.exists("secret", GRPC_TOKEN_SECRET):
                res = self.kube(component, ["get", "secret", GRPC_TOKEN_SECRET, "--namespace", self.ns, "-o", "json"])
                try:
                    stored = json.loads(res.stdout)["data"]
                    tokens = {"BFF_ADMIN_NOTIFICATION_GRPC_SERVICE_TOKEN": stored["NOTIFICATION_GRPC_SERVICE_TOKEN"]}
                except (ValueError, KeyError):
                    raise DeployError(component + ": NOTIFICATION_GRPC_SERVICE_TOKEN missing in " + GRPC_TOKEN_SECRET)
                for prefix, service in CITIZEN_FLOW:
                    if prefix + "_GRPC_SERVICE_TOKEN" in stored:
                        tokens["BFF_ADMIN_" + prefix + "_GRPC_SERVICE_TOKEN"] = stored[prefix + "_GRPC_SERVICE_TOKEN"]
                    else:
                        _log(logging.WARNING, "deploy_edge", "no gRPC token; " + service + " operations stay unavailable",
                             component=component, error_code="grpc_token_absent")
                for prefix, service, token_key in BFF_TOKEN_SERVICES:
                    if token_key in stored:
                        tokens["BFF_ADMIN_" + prefix + "_GRPC_SERVICE_TOKEN"] = stored[token_key]
                    else:
                        _log(logging.WARNING, "deploy_edge", "no gRPC token; " + service + " operations stay unavailable",
                             component=component, error_code="grpc_token_absent")
                self.apply(component, secret("bff-admin-secrets", self.ns, data=tokens), server_side=True)
                extra = ["--set-string", "config.existingSecret=bff-admin-secrets"]
        else:
            env = {"GATEWAY_BFF_ADMIN_URI": "http://bff-admin." + self.domain + ":8080", "GATEWAY_KEYCLOAK_URI": self.keycloak_url,
                   "GATEWAY_KEYCLOAK_REALM": self.realm, "GATEWAY_OIDC_ISSUER": self.issuer,
                   "GATEWAY_OIDC_AUDIENCE": "identity-svc", "GATEWAY_OIDC_JWKS_URI": self.jwks,
                   "GATEWAY_OIDC_ALLOW_HTTP_JWKS": "true", "SUMAK_ENV": n, "SUMAK_ENVIRONMENT": n,
                   "SERVER_SSL_CERTIFICATE": "file:/etc/tls/tls.crt", "SERVER_SSL_CERTIFICATE_PRIVATE_KEY": "file:/etc/tls/tls.key"}
            self.ensure_gateway_tls()
            env.update(self.firebase)
            if not self.firebase:
                _log(logging.WARNING, "deploy_edge", "no Firebase web configuration; browser push stays disabled",
                     component=component, error_code="firebase_not_configured")
                self.emit("WARN " + component + ": browser push disabled (set SUMAK_FIREBASE_*)")
            if self.notify:
                w = self.webhook_values(component)
                self.apply(component, secret("api-gateway-notify", self.ns, data={
                    "SUMAK_NOTIFY_WEBHOOK_URL": b64(w["url"]), "SUMAK_NOTIFY_WEBHOOK_CREDENTIAL": b64(w["credential"]),
                    "SUMAK_NOTIFY_WEBHOOK_HMAC_KEY": b64(w["hmac"])}), server_side=True)
                _log(logging.INFO, "deploy_edge", "webhook settings applied", component=component)
            if self.exists("secret", "api-gateway-notify"):
                extra = ["--set-string", "config.existingSecret=api-gateway-notify"]
        self.apply(component, configmap(component + "-env", self.ns, env))
        self.helm(component, component + "-values.yaml", extra)
        self.restart_and_wait(component)
        _log(logging.INFO, "deploy_edge", "done", component=component)

    def ensure_gateway_tls(self) -> None:
        """Self-signed certificate for the load balancer hop, generated once; delete the Secret to renew it."""
        if self.exists("secret", "api-gateway-tls"):
            _log(logging.INFO, "deploy_edge", "api-gateway-tls already present; kept", component="api-gateway")
            return
        host = "api-gateway." + self.domain
        # Key and certificate come back on stdout and go straight to kubectl's stdin: nothing touches the disk.
        res = self._run("api-gateway", ["openssl", "req", "-x509", "-newkey", "rsa:2048", "-sha256", "-nodes", "-days", "365",
                                        "-subj", "/CN=" + host, "-addext", "subjectAltName=DNS:" + host + ",DNS:localhost",
                                        "-keyout", "/dev/stdout"], self.env, None, True, "openssl req")
        key, cert = _PEM_KEY.search(res.stdout), _PEM_CERT.search(res.stdout)
        if not key or not cert:
            raise DeployError("api-gateway: openssl did not return a certificate and key")
        self.leaked.append(key.group(0))
        self.apply("api-gateway", secret("api-gateway-tls", self.ns, data={"tls.crt": b64(cert.group(0)), "tls.key": b64(key.group(0))},
                                         type_="kubernetes.io/tls"))
        _log(logging.INFO, "deploy_edge", "api-gateway-tls created", component="api-gateway")


# ---------------------------------------------------------------- orchestration

def plan_lines(environment: str, account_id: str, components: Sequence[str], skip_wait: bool) -> List[str]:
    reg = registry_for(account_id, environment)
    lines = ["PLAN deploy " + environment + " -> namespace " + namespace_for(environment) + (" (--skip-wait)" if skip_wait else "")]
    for stage, group in (("platform", PLATFORM), ("services", SERVICES), ("edge", EDGE)):
        for c in group:
            if c in components:
                suffix = "" if c == "grpc-headless" else "  image " + reg + "/" + c + "@<digest from .sumak/digests-" + environment + ".json>"
                lines.append("PLAN " + stage + ": " + c + suffix)
    return lines


def run_deploy(environment, account_id: str, env: Dict[str, str], repo_root: str, only: Optional[str] = None,
               dry_run: bool = False, skip_wait: bool = False, runner=access.default_runner,
               emit: Callable[[str], None] = print, settings: Optional[Mapping[str, str]] = None, **tunnel_kwargs) -> int:
    access.setup_logging()
    name = environment.name
    settings = os.environ if settings is None else settings
    components = select_components(only, name)
    _log(logging.INFO, "deploy", "start", environment=name, components=",".join(components), dry_run=dry_run, skip_wait=skip_wait)
    # Everything below is local: any failure here happens before an AWS or cluster call.
    check_files(repo_root, name, components)
    digests = load_digests(repo_root, name, components)
    firebase = firebase_settings(settings, components)
    fcm = fcm_credential(settings, components)
    derive = False  # qa/prod without an explicit URL take it from the n8n Terraform output
    if name in ("qa", "prod"):
        settings = {"NOTIFY_AWS_PROFILE": environment.aws_profile, "NOTIFY_AWS_ACCOUNT_ID": account_id, **settings}
        derive = not settings.get("NOTIFY_WEBHOOK_URL") and any(c in NOTIFY_COMPONENTS for c in components)

    def checked_notify() -> Optional[Notify]:
        found = notify_settings(settings, components)
        if found and name in ("qa", "prod") and (
                found.profile != environment.aws_profile or found.account_id != account_id):
            raise DeployError("n8n must use the deployment environment's own profile and account")
        return found

    notify = None if derive else checked_notify()
    if dry_run:
        if derive:
            emit("PLAN notify: webhook URL from the " + name + " n8n Terraform output")
        for line in plan_lines(name, account_id, components, skip_wait):
            emit(line)
        _log(logging.INFO, "deploy", "dry run complete; no AWS or cluster call", environment=name)
        return 0

    dep = Deployer(environment, account_id, env, repo_root, runner, digests, notify, skip_wait, emit, settings)
    dep.firebase, dep.fcm = firebase, fcm
    if name == "qa" and not dep.web_origin and set(components).intersection(("keycloak", "identity-svc", *EDGE)):
        raise DeployError("Set SUMAK_QA_WEB_ORIGIN before deploying QA OIDC components")
    # Account guard (STS) and image existence: still before any cluster change.
    got = dep._run("sts", ["aws", "--profile", environment.aws_profile, "--region", access.REGION, "sts", "get-caller-identity",
                           "--query", "Account", "--output", "text"], env, None, True, "sts get-caller-identity").stdout.strip()
    if got != account_id:
        raise DeployError("not the " + name + " account: the credentials resolve to a different account than " + name)
    if derive:
        settings = {**settings, "NOTIFY_WEBHOOK_URL": n8n_webhook_url(dep._run, environment, account_id, env)}
        notify = dep.notify = checked_notify()
    if notify:
        n_got = dep._run("sts", ["aws", "--profile", notify.profile, "--region", access.REGION, "sts", "get-caller-identity",
                                 "--query", "Account", "--output", "text"], env, None, True, "sts get-caller-identity (n8n)").stdout.strip()
        if n_got != notify.account_id:
            raise DeployError("NOTIFY_AWS_PROFILE does not resolve to NOTIFY_AWS_ACCOUNT_ID (not the n8n account)")
    for c in components:
        if c in digests:
            dep.aws(c, ["ecr", "describe-images", "--repository-name", "sumak/" + name + "/" + c, "--image-ids",
                        "imageDigest=" + digests[c], "--query", "imageDetails[0].imageDigest", "--output", "text"],
                    what="ecr describe-images")
    done: List[str] = []
    try:
        with access.terminate_on_signals(), access.eks_access(environment, repo_root, env, runner, **tunnel_kwargs) as eks:
            dep.kenv["KUBECONFIG"] = eks["kubeconfig"]
            svc = [c for c in SERVICES if c in components]
            info = None
            if svc or (name == "qa" and "keycloak" in components):
                info = access.find_rds(runner, env, environment.aws_profile, access.rds_identifier(environment))
            dep.platform(components, info)
            done += [c for c in PLATFORM if c in components]
            for c in svc:
                dep.service(c, info.host, info.port)
                done.append(c)
            for c in EDGE:
                if c in components:
                    dep.edge(c)
                    done.append(c)
    except AccessError as exc:
        _log(logging.ERROR, "deploy", "access failed", environment=name, error_code="access_failed")
        raise DeployError(dep.redact(str(exc)))
    except DeployError as exc:
        _log(logging.ERROR, "deploy", "deploy stopped", environment=name, error_code="deploy_failed", completed=",".join(done))
        raise DeployError(dep.redact(str(exc)) + " (completed before the failure: " + (", ".join(done) or "none") + ")")
    _log(logging.INFO, "deploy", "done", environment=name, components=",".join(components))
    emit("deploy " + name + ": " + ", ".join(components) + " rolled out" + (" (rollout waits skipped)" if skip_wait else ""))
    return 0
