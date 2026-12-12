# QA scripts (account 183172833766)

Run with `AWS_CONFIG_FILE`/`AWS_SHARED_CREDENTIALS_FILE` pointing to the Claude
profiles and `AWS_PROFILE=sumak-qa`; each script refuses any other account. The
EKS API is private: open an SSM port forward through the bastion and use a
`KUBECONFIG` that targets it. Images are deployed only by `sha256` digest from
`sumak/qa/*` ECR repositories. Secrets are generated or read in place and never
printed; nothing is copied from another environment.

Note: `bootstrap_qa_database.sh` is superseded by `./sumak db-bootstrap qa` (tunnel, idempotent SQL, all four
services); the script stays for reference.

Note: `deploy_qa_platform.sh`, `deploy_qa_service.sh` and `deploy_qa_edge.sh` are superseded by `./sumak deploy qa`
(SCRUM-290); the scripts stay for reference.

Order:

1. `bootstrap_qa_database.sh` (once): creates the four database owners and logins
   (identity, config, citizen, notification) and stores their passwords in Secrets
   Manager. Needs an SSM tunnel to RDS (`DB_HOST`, `DB_LOCAL_PORT`, `RDS_CA`,
   `MASTER_SECRET_ARN`).
2. `deploy_qa_platform.sh <kafka> <keycloak> <rabbitmq>`: Kafka (topics auto-created with the
   `qa.` prefix), RabbitMQ, Keycloak with the synthetic realm, the Keycloak events
   user for notification-svc, and the in-cluster Secrets (`keycloak-secrets`,
   `rabbitmq-secrets`, `grpc-service-tokens`).
3. `deploy_qa_service.sh identity|config|citizen|notification <digest>`: runtime
   Secrets, migration Job, Helm release. `DB_HOST` is the RDS endpoint. Optional
   `NOTIFY_WEBHOOK_URL` (config, notification) enables the n8n sender.
4. `deploy_qa_edge.sh bff-admin|api-gateway <digest>`: bff-admin first.

Smoke: `kubectl -n sumak-qa get pods`, then each service answers
`/health/ready` through `kubectl port-forward`.
