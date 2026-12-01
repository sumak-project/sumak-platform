// Without APP_ENV this returns app.json unchanged (laptop proxy, Expo Go, web).
const { environment } = require('./environments');

module.exports = ({ config }) => {
  const appEnv = process.env.APP_ENV;
  if (!appEnv) return config;
  const selected = environment(appEnv);

  // Inlined into the JavaScript bundle by Babel; read by src/api/config.ts.
  process.env.EXPO_PUBLIC_APP_ENV = appEnv;
  process.env.EXPO_PUBLIC_API_BASE_URL = selected.apiBaseUrl;
  process.env.EXPO_PUBLIC_REALM = selected.realm;

  let selfSignedCa;
  if (selected.selfSignedCaVariable) {
    const path = process.env[selected.selfSignedCaVariable];
    selfSignedCa = { path, variable: selected.selfSignedCaVariable, host: new URL(selected.apiBaseUrl).hostname };
  }

  return {
    ...config,
    name: selected.name,
    icon: './assets/icon.png',
    // Also required: without it the SDK 51 template references a missing splash colour.
    splash: { image: './assets/icon.png', resizeMode: 'contain', backgroundColor: '#FFFFFF' },
    android: {
      ...config.android,
      package: selected.androidPackage,
      // Added by the template; the app only needs the network.
      blockedPermissions: [
        'android.permission.READ_EXTERNAL_STORAGE',
        'android.permission.WRITE_EXTERNAL_STORAGE',
        'android.permission.SYSTEM_ALERT_WINDOW',
      ],
      adaptiveIcon: { foregroundImage: './assets/icon.png', backgroundColor: '#FFFFFF' },
    },
    plugins: [...(config.plugins ?? []), ['./plugins/withNetworkSecurity', { selfSignedCa }]],
  };
};
