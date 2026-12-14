# QA n8n runtime operations

The QA n8n host reaches the bastion-managed private SSM endpoints over TCP 443.
The QA account Terraform rule permits this only from the n8n security group to
the endpoint security group; do not broaden the source or port.

The PostgreSQL container's QA tmpfs ownership options are rendered through the
Terraform-managed Compose configuration. Keep these settings scoped to QA.
Existing hosts do not inherit the configuration change: rebootstrap them only
through an explicitly approved operation. No apply or host change is implied
by this note.

See the [QA operator guide](../../../../../../scripts/qa/README.md) for operational
constraints and evidence requirements.
