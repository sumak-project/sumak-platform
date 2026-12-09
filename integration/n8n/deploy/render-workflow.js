// Derives the workflow of another environment served by the same instance from the
// versioned export: own webhook path, secrets, label, destination and dedup records.
// Usage: node render-workflow.js <export.json> <ENVIRONMENT> <output.json>
const fs = require('fs');

const [source, environment, target] = process.argv.slice(2);
if (!source || !/^[A-Z]{2,8}$/.test(environment || '') || !target) {
  throw new Error('usage: render-workflow.js <export.json> <ENVIRONMENT> <output.json>');
}
const lower = environment.toLowerCase();
const scoped = [
  'SUMAK_ENVIRONMENT', 'SUMAK_NOTIFY_WEBHOOK_CREDENTIAL', 'SUMAK_NOTIFY_WEBHOOK_HMAC_KEY',
  'SUMAK_TELEGRAM_TEST_CHAT_ID', 'TELEGRAM_BOT_TOKEN', 'SUMAK_NOTIFY_STATE_DIR',
];
let text = fs.readFileSync(source, 'utf8');
for (const name of scoped) {
  text = text.split(`$env.${name}`).join(`$env.${environment}_${name}`);
}
// Without its own setting the default record directory must differ too.
text = text.split("'/home/node/.n8n/sumak-notify'")
  .join(`'/home/node/.n8n/sumak-notify-${lower}'`);

const workflow = JSON.parse(text);
workflow.id = `sumakNotifyTg${environment}`;
workflow.name = `${workflow.name} (${environment})`;
const webhook = workflow.nodes.find((node) => node.type === 'n8n-nodes-base.webhook');
webhook.parameters.path = `v1/${lower}/notify-telegram`;
webhook.webhookId = `${webhook.webhookId}-${lower}`;
fs.writeFileSync(target, JSON.stringify(workflow));
