'use strict';
/* JSON log lines on stderr with the SUMAK field scheme (AGENTS.md, "Logging standard"). Four levels, no FATAL. */
const { randomUUID } = require('node:crypto');

const LEVELS = ['DEBUG', 'INFO', 'WARN', 'ERROR'];
const CORRELATION_ID = randomUUID();

function createLogger({ service, version, environment, debug = false, write = (line) => process.stderr.write(`${line}\n`) }) {
  const emit = (level, message, fields = {}) => {
    if (level === 'DEBUG' && !debug) return;
    write(
      JSON.stringify({
        timestamp: new Date().toISOString(),
        level,
        service,
        version,
        environment,
        message,
        correlation_id: CORRELATION_ID,
        ...fields,
      }),
    );
  };
  return Object.fromEntries(LEVELS.map((level) => [level.toLowerCase(), (m, f) => emit(level, m, f)]));
}

module.exports = { createLogger, LEVELS };
