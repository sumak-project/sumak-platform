// Disables cleartext traffic and, when a self-signed certificate is given, trusts it for one host.
const fs = require('fs');
const path = require('path');
const { AndroidConfig, withAndroidManifest, withDangerousMod } = require('expo/config-plugins');

const CA_RESOURCE = 'sumak_selfsigned_ca';

function readCertificate({ path: file, variable }) {
  if (!file) throw new Error(`Set ${variable} to the path of the public gateway certificate (PEM)`);
  const pem = fs.readFileSync(file, 'utf8').trim();
  // Exactly one certificate and nothing else, so a key can never end up inside the APK.
  if (!/^-----BEGIN CERTIFICATE-----\r?\n[A-Za-z0-9+/=\r\n]+-----END CERTIFICATE-----$/.test(pem)) {
    throw new Error(`${variable} must point to a single PEM certificate`);
  }
  return `${pem}\n`;
}

const securityConfig = (host) => `<?xml version="1.0" encoding="utf-8"?>
<network-security-config>
    <base-config cleartextTrafficPermitted="false" />
    <domain-config cleartextTrafficPermitted="false">
        <domain includeSubdomains="false">${host}</domain>
        <trust-anchors>
            <certificates src="@raw/${CA_RESOURCE}" />
        </trust-anchors>
    </domain-config>
</network-security-config>
`;

module.exports = function withNetworkSecurity(config, { selfSignedCa } = {}) {
  config = withAndroidManifest(config, (mod) => {
    const application = AndroidConfig.Manifest.getMainApplicationOrThrow(mod.modResults);
    application.$['android:usesCleartextTraffic'] = 'false';
    if (selfSignedCa) application.$['android:networkSecurityConfig'] = '@xml/network_security_config';
    return mod;
  });
  if (!selfSignedCa) return config;

  return withDangerousMod(config, [
    'android',
    (mod) => {
      const resources = path.join(mod.modRequest.platformProjectRoot, 'app/src/main/res');
      const write = (file, content) => {
        const target = path.join(resources, file);
        fs.mkdirSync(path.dirname(target), { recursive: true });
        fs.writeFileSync(target, content);
      };
      write(`raw/${CA_RESOURCE}.crt`, readCertificate(selfSignedCa));
      write('xml/network_security_config.xml', securityConfig(selfSignedCa.host));
      return mod;
    },
  ]);
};
