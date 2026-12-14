// Packages the desktop shell for one environment: node scripts/build.mjs <dev|qa|prod> [linux|win|mac]
import { existsSync, mkdirSync, readdirSync, writeFileSync } from 'node:fs';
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
// The locked electron-builder, run by this Node binary: nothing is looked up in PATH.
const result = spawnSync(
  process.execPath,
  [
    require.resolve('electron-builder/cli.js'),
    flag,
    '--publish=never',
    `-c.productName=${productName}`,
    `-c.appId=ec.edu.uce.sumak.desktop${environment === 'prod' ? '' : `.${environment}`}`,
    // from/to keeps the file at the root of resources/, where the shell reads it.
    '-c.extraResources.from=build/environment.json',
    '-c.extraResources.to=environment.json',
    '-c.files=src/**',
    `-c.directories.output=dist/${environment}`,
  ],
  { stdio: 'inherit' },
);
if (result.status !== 0) process.exit(result.status ?? 1);

// A package without this file silently falls back to QA, so its absence fails the build.
const output = `dist/${environment}`;
const unpacked = readdirSync(output).filter((name) => name.endsWith('-unpacked') || name.startsWith('mac'));
const baked = unpacked.some((name) =>
  name.startsWith('mac')
    ? existsSync(`${output}/${name}/${productName}.app/Contents/Resources/environment.json`)
    : existsSync(`${output}/${name}/resources/environment.json`),
);
if (!baked) {
  console.error(`environment.json is missing from the ${environment} package`);
  process.exit(1);
}
