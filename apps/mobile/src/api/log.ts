import { version } from '../../package.json';

export type LogLevel = 'DEBUG' | 'INFO' | 'WARN' | 'ERROR';

interface LogFields {
  operation: string;
  message: string;
  correlation_id?: string;
  duration_ms?: number;
  error_code?: string;
}

const SINKS = { DEBUG: 'debug', INFO: 'info', WARN: 'warn', ERROR: 'error' } as const;

/** One JSON line per event. Callers pass fixed messages only: never tokens, user text or coordinates. */
export function log(level: LogLevel, fields: LogFields): void {
  const environment = process.env.EXPO_PUBLIC_APP_ENV ?? 'local';
  // DEBUG is off by default outside development environments.
  if (level === 'DEBUG' && environment !== 'local' && environment !== 'dev') return;
  console[SINKS[level]](JSON.stringify({
    timestamp: new Date().toISOString(), level, service: 'mobile', version, environment,
    correlation_id: null, trace_id: null, span_id: null, ...fields,
  }));
}
