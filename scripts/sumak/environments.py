"""SUMAK environment registry (SCRUM-182); Python>=3.9 stdlib only.

One frozen `Environment` per deployable environment. Names were read from the Terraform roots under
infra/accounts/<account>/us-east-1/<env> (versions.tf backend blocks, state-backend main.tf, eks and
bastion main.tf), never guessed. Only DEV has an integration account; QA and PROD are single-account.
"""
from __future__ import annotations

import os
from dataclasses import dataclass
from typing import Tuple

REGION = "us-east-1"
ROOTS = ("state-backend", "network", "network-boundaries", "ecr", "ecr-platform",
         "bastion", "eks", "admin-access", "postgresql")  # ordered; same for every environment
EXCLUDED_ROOTS = ("n8n", "n8n-connectivity", "alb")  # dev: later slice
# SCRUM-285: QA and PROD also plan the entry/automation roots, after the core roots (dependency order).
# QA: alb (certificate_arn optional; self-signed when absent) and n8n-connectivity (defaults only; reads network remote state).
# PROD: alb and n8n (no variables). PROD has no n8n-connectivity root; QA has no n8n root.
ROOTS_QA = ROOTS + ("alb", "n8n-connectivity")
ROOTS_PROD = ROOTS + ("alb", "n8n")


@dataclass(frozen=True)
class Environment:
    name: str
    key_prefix: str                # credentials.env key prefix, e.g. SUMAK_QA
    aws_profile: str               # profile written to the temporary AWS config
    state_bucket_prefix: str       # bucket: <prefix>-tfstate-<account_id>-us-east-1
    account_dir_rel: str           # Terraform roots directory, relative to the repo root
    cluster_name: str              # EKS cluster name (eks/main.tf control plane `name`)
    bastion_name_tag: str          # Name tag of the SSM bastion instance
    needs_integration_account: bool = False
    roots: Tuple[str, ...] = ROOTS
    excluded_roots: Tuple[str, ...] = ()
    state_key: str = "us-east-1/{env}/{root}/terraform.tfstate"

    @property
    def telegram_bot_token_key(self) -> str:
        return self.key_prefix + "_TELEGRAM_BOT_TOKEN"

    @property
    def telegram_chat_id_key(self) -> str:
        return self.key_prefix + "_TELEGRAM_CHAT_ID"

    @property
    def certificate_arn_key(self) -> str:
        return self.key_prefix + "_CERTIFICATE_ARN"

    def state_bucket(self, account_id: str) -> str:
        return self.state_bucket_prefix + "-tfstate-" + account_id + "-" + REGION

    def state_key_for(self, root: str) -> str:
        return self.state_key.format(env=self.name, root=root)


def _env(name: str, key_prefix: str, profile: str, bucket_prefix: str, account: str,
         cluster: str, integration: bool = False, roots: Tuple[str, ...] = ROOTS,
         excluded: Tuple[str, ...] = ()) -> Environment:
    return Environment(
        name=name, key_prefix=key_prefix, aws_profile=profile, state_bucket_prefix=bucket_prefix,
        account_dir_rel=os.path.join("infra", "accounts", account, REGION, name),
        cluster_name=cluster, bastion_name_tag=cluster + "-bastion", needs_integration_account=integration,
        roots=roots, excluded_roots=excluded)


ENVIRONMENTS = {
    "dev": _env("dev", "SUMAK_DEV", "sumak-dev", "sumak-dev", "sumak-dev", "sumak-dev", integration=True, excluded=EXCLUDED_ROOTS),
    "qa": _env("qa", "SUMAK_QA", "sumak-qa", "sumak-qa", "sumak-qa", "sumak-qa", roots=ROOTS_QA, excluded=("n8n",)),
    "prod": _env("prod", "SUMAK_PROD", "sumak-prod-core", "sumak-prod", "sumak-prod-core", "sumak-prod", roots=ROOTS_PROD,
         excluded=("n8n-connectivity",)),
}


def get_environment(name: str) -> Environment:
    try:
        return ENVIRONMENTS[name]
    except KeyError:
        raise ValueError("unknown environment: " + str(name) + " (supported: " + ", ".join(ENVIRONMENTS) + ")")
