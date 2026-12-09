// Packages the desktop shell for one environment: node scripts/build.mjs <dev|qa|prod> [linux|win|mac]
import { mkdirSync, writeFileSync } from 'node:fs';
import { spawnSync } from 'node:child_process';
import { createRequire } from 'node:module';

const require = createRequire(import.meta.url);
const { ENVIRONMENTS } = require('../src/policy.js');
const [environment = 'qa', platform = 'linux'] = process.argv.slice(2);
if (!(environment in ENVIRONMENTS)) {
  console.error(`environment must be one of ${Object.keys(ENVIRONMENTS).join(', ')}`);
  process.exit(2);
}
const flag = { linux: '--linux', win: '--win', mac: '--mac' }[platform];
if (!flag) {
  console.error('platform must be linux, win or mac');
  process.exit(2);
}

// The chosen environment travels inside the package; the shell reads it from resources/environment.json.
mkdirSync('build', { recursive: true });
writeFileSync('build/environment.json', `${JSON.stringify({ environment })}\n`);

const productName = environment === 'prod' ? 'SUMAK' : `SUMAK ${environment.toUpperCase()}`;
const result = spawnSync(
  'npx',
  [
    'electron-builder',
    flag,
    '--publish=never',
    `-c.productName=${productName}`,
    `-c.appId=ec.edu.uce.sumak.desktop${environment === 'prod' ? '' : `.${environment}`}`,
    '-c.extraResources=build/environment.json',
    '-c.files=src/**',
    `-c.directories.output=dist/${environment}`,
  ],
  { stdio: 'inherit' },
);
process.exit(result.status ?? 1);
