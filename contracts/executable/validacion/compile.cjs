#!/usr/bin/env node
"use strict";
// Compiles one GraphQL SDL, AsyncAPI or OpenAPI document with the pinned official library.
const fs = require("node:fs");
const path = require("node:path");

const compilers = {
  graphql(source, file) {
    const { Source, buildSchema, extendSchema, parse, validateSchema } = require("graphql");
    // An extension has no standalone query root. Validate the frozen base
    // independently first, then check every extension against that type system.
    const extensionBases = {
      "citizen-registration-v1.graphqls": "identity-v1.graphqls",
      "media-v1.graphqls": "incident-v1.graphqls",
    };
    const baseName = extensionBases[path.basename(file)];
    if (baseName) {
      const base = path.join(path.dirname(file), baseName);
      const schema = buildSchema(new Source(fs.readFileSync(base, "utf8"), base));
      const extended = extendSchema(schema, parse(new Source(source, file)));
      return [...validateSchema(schema), ...validateSchema(extended)].map(String);
    }
    // buildSchema validates the SDL (including directive declarations and
    // usage); validateSchema validates the resulting type system.
    const errors = validateSchema(buildSchema(new Source(source, file)));
    return errors.map(String);
  },
  async asyncapi(source, file) {
    const { Parser } = require("@asyncapi/parser");
    const { document, diagnostics } = await new Parser().parse(source, { source: file });
    const errors = diagnostics
      .filter((item) => item.severity === 0)
      .map((item) => {
        const line = item.range ? item.range.start.line + 1 : "?";
        return `${file}:${line} ${item.path.join(".")}: ${item.message}`;
      });
    if (!document && errors.length === 0) errors.push(`${file}: no document was produced`);
    console.log(`diagnostics: ${diagnostics.length} total, ${errors.length} error(s)`);
    return errors;
  },
  async openapi(source, file) {
    // Only local references are accepted, so validation stays hermetic.
    if (/\$ref["']?\s*:(?!\s*["']?#)/.test(source)) {
      return [`${file}: only local "#/..." references are allowed`];
    }
    const { validate } = require("@readme/openapi-parser");
    const result = await validate(file, { resolve: { external: false, http: false } });
    return result.valid ? [] : result.errors.map((item) => `${file}: ${item.message}`);
  },
};

async function main() {
  const [kind, file, ...extra] = process.argv.slice(2);
  if (!Object.hasOwn(compilers, kind) || !file || extra.length) {
    throw new Error("usage: compile.cjs <graphql|asyncapi|openapi> <file>");
  }
  const errors = await compilers[kind](fs.readFileSync(file, "utf8"), file);
  if (errors.length) throw new Error(errors.join("\n"));
  console.log(`compiled: ${file}`);
}

main().catch((error) => {
  console.error(error.message);
  process.exitCode = 1;
});
