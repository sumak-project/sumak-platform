#!/usr/bin/env bash
# Writes ci.auto.tfvars.json for a PROD Terraform root with the values that have
# no default, read from the account itself. Read-only against AWS.
# Usage: terraform_vars.sh <root name> <prod roots directory>
set -euo pipefail

root="${1:?usage: terraform_vars.sh <root> <prod roots directory>}"
base="${2:?missing prod roots directory}"
export AWS_PROFILE="${AWS_PROFILE:-sumak-prod-core}" AWS_REGION="${AWS_REGION:-us-east-1}"

log() { printf '{"level":"%s","operation":"terraform_vars","message":"%s"}\n' "$1" "$2" >&2; }
# A missing value stops the run instead of reaching Terraform as "None".
required() {
  if [[ -z "$2" || "$2" == None || "$2" == null ]]; then
    log ERROR "missing value for $1; apply the roots it depends on first"
    exit 1
  fi
  printf '%s' "$2"
}
network_output() {
  terraform -chdir="$base/network" init -input=false -lockfile=readonly >/dev/null
  terraform -chdir="$base/network" output -json "$1"
}
role_arn() {
  required "$1 role" "$(aws iam list-roles --query "Roles[?contains(RoleName, '$1')].Arn | [0]" --output text)"
}
group_id() {
  required "security group $1" "$(aws ec2 describe-security-groups \
    --filters "Name=group-name,Values=$1" --query 'SecurityGroups[0].GroupId' --output text)"
}

case "$root" in
  eks)
    subnets="$(network_output subnet_ids_by_tier)"
    vars="$(jq -n --arg cluster "$(role_arn LabEksClusterRole)" --arg node "$(role_arn LabEksNodeRole)" \
      --argjson subnets "$subnets" \
      '{cluster_role_arn: $cluster, node_role_arn: $node,
        private_subnet_ids: [$subnets.application[]], availability_zones: ($subnets.application | keys)}')"
    ;;
  bastion)
    counts="$(aws ec2 describe-instances --filters Name=instance-state-name,Values=running \
      --query 'Reservations[].Instances[].CpuOptions' --output json |
      jq '{existing_running_ec2_count: length,
           existing_running_vcpu_count: ([.[] | .CoreCount * .ThreadsPerCore] | add // 0)}')"
    vars="$counts"
    ;;
  postgresql)
    subnets="$(network_output subnet_ids_by_tier)"
    vpc="$(network_output vpc_id | jq -r .)"
    cluster_group="$(required "EKS cluster security group" "$(aws eks describe-cluster --name sumak-prod \
      --query 'cluster.resourcesVpcConfig.clusterSecurityGroupId' --output text)")"
    vars="$(jq -n --arg vpc "$vpc" --arg services "$cluster_group" --arg admin "$(group_id sumak-prod-bastion)" \
      --argjson subnets "$subnets" \
      '{vpc_id: $vpc, private_data_subnet_ids: [$subnets.data[]],
        identity_service_security_group_id: $services, config_service_security_group_id: $services,
        admin_security_group_id: $admin}')"
    ;;
  alb)
    vars="$(jq -n --arg arn "$(required SUMAK_PROD_CERTIFICATE_ARN "${SUMAK_PROD_CERTIFICATE_ARN:-}")" \
      '{certificate_arn: $arn}')"
    ;;
  state-backend | network | network-boundaries | ecr | ecr-platform | n8n | admin-access)
    vars='{}'
    ;;
  *)
    log ERROR "unknown root"
    exit 1
    ;;
esac

printf '%s\n' "$vars" > "$base/$root/ci.auto.tfvars.json"
log INFO "variables written for $root"
