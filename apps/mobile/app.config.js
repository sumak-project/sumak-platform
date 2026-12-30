// Without APP_ENV this returns app.json unchanged (laptop proxy, Expo Go, web).
const { environment } = require('./environments');

module.exports = ({ config }) => {
  const appEnv = process.env.APP_ENV;
  if (!appEnv) return config;
  const selected = environment(appEnv);

  // Inlined into the JavaScript bundle by Babel; read by src/api/config.ts.
  process.env.EXPO_PUBLIC_APP_ENV = appEnv;
  process.env.EXPO_PUBLIC_API_BASE_URLS = selected.apiBaseUrls.join(',');
  process.env.EXPO_PUBLIC_REALM = selected.realm;

  let selfSignedCa;
  if (selected.selfSignedCaVariable) {
    const path = process.env[selected.selfSignedCaVariable];
    if (path || !selected.selfSignedCaOptional) selfSignedCa = { path, variable: selected.selfSignedCaVariable, host: new URL(selected.apiBaseUrls[0]).hostname };
  }

  // Firebase (push) is part of the build only when the file exists and contains this build's package.
  // The file is a secret-class artifact: never committed, injected by path (see README).
  const googleServicesFile = process.env.SUMAK_GOOGLE_SERVICES_FILE;
  const firebase = Boolean(googleServicesFile);

  return {
    ...config,
    name: selected.name,
    icon: './assets/icon.png',
    // Also required: without it the SDK 51 template references a missing splash colour.
    splash: { image: './assets/icon.png', resizeMode: 'contain', backgroundColor: '#FFFFFF' },
    android: {
      ...config.android,
      package: selected.androidPackage,
      ...(firebase ? { googleServicesFile } : {}),
      // Added by the template; the app only needs the network.
      blockedPermissions: [
        'android.permission.READ_EXTERNAL_STORAGE',
        'android.permission.WRITE_EXTERNAL_STORAGE',
        'android.permission.SYSTEM_ALERT_WINDOW',
      ],
      // Android 13+ runtime notification permission (requested after sign-in).
      // Location is read only while the citizen reports an incident (foreground).
      permissions: [
        'android.permission.POST_NOTIFICATIONS',
        'android.permission.ACCESS_COARSE_LOCATION',
        'android.permission.ACCESS_FINE_LOCATION',
      ],
      adaptiveIcon: { foregroundImage: './assets/icon.png', backgroundColor: '#FFFFFF' },
    },
    plugins: [
      ...(config.plugins ?? []),
      ...(firebase ? ['@react-native-firebase/app'] : []),
      ['./plugins/withNetworkSecurity', { selfSignedCa }],
    ],
  };
};
