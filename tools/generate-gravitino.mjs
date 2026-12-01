import fs from 'node:fs';
import path from 'node:path';
import crypto from 'node:crypto';
import { createRequire } from 'node:module';
import { fileURLToPath } from 'node:url';

const root = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const require = createRequire(path.join(root, 'apps/web/package.json'));
const yaml = require('js-yaml');
const contractRoot = path.join(root, 'contracts/upstream/gravitino');
const directory = path.join(contractRoot, '2.0.0-dev-f3fe94d14');
for (const line of fs.readFileSync(path.join(directory, '..', 'checksums.sha256'), 'utf8').trim().split(/\r?\n/)) {
  const [expected, relative] = line.split('  ');
  const file = path.resolve(directory, '..', relative);
  if (!file.startsWith(contractRoot + path.sep)) throw new Error('Checksum path outside pinned contracts');
  if (crypto.createHash('sha256').update(fs.readFileSync(file)).digest('hex') !== expected) throw new Error(`Pinned upstream contract changed: ${relative}`);
}
const documents = new Map();
function load(file) {
  if (!file.startsWith(directory + path.sep)) throw new Error('Reference outside pinned contract');
  if (!documents.has(file)) documents.set(file, yaml.load(fs.readFileSync(file, 'utf8')));
  return documents.get(file);
}
function resolve(value, file) {
  if (!value?.$ref) return [value, file];
  const [relative, fragment] = value.$ref.split('#');
  file = relative ? path.resolve(path.dirname(file), relative) : file;
  let result = load(file);
  for (const part of (fragment ?? '').split('/').slice(1)) result = result[decodeURIComponent(part).replaceAll('~1', '/').replaceAll('~0', '~')];
  if (result === undefined) throw new Error(`Unresolved reference ${value.$ref}`);
  return resolve(result, file);
}
function schema(value, file, seen = new Set(), depth = 0) {
  if (!value) return {};
  if (depth > 12 || (value.$ref && seen.has(file + ':' + value.$ref))) return { type: 'object', additionalProperties: true };
  const nextSeen = new Set(seen);
  if (value.$ref) nextSeen.add(file + ':' + value.$ref);
  const title = value.$ref?.split('/').at(-1);
  [value, file] = resolve(value, file);
  let result = {};
  for (const key of ['type', 'enum', 'format', 'default', 'minimum', 'maximum', 'minItems', 'maxItems', 'minLength', 'maxLength', 'pattern', 'nullable']) if (value[key] !== undefined) result[key] = value[key];
  if (title) result.title = title;
  if (value.description) result.description = value.description.replace(/\s+/g, ' ').slice(0, 240);
  if (value.properties) result.properties = Object.fromEntries(Object.entries(value.properties).map(([key, child]) => [key, schema(child, file, nextSeen, depth + 1)]));
  if (value.required) result.required = value.required;
  if (value.items) result.items = schema(value.items, file, nextSeen, depth + 1);
  if (value.additionalProperties !== undefined) result.additionalProperties = typeof value.additionalProperties === 'object' ? schema(value.additionalProperties, file, nextSeen, depth + 1) : value.additionalProperties;
  for (const key of ['oneOf', 'anyOf']) if (value[key]) result[key] = value[key].map(child => schema(child, file, nextSeen, depth + 1));
  for (const child of value.allOf ?? []) {
    const expanded = schema(child, file, nextSeen, depth + 1);
    result = { ...result, ...expanded, properties: { ...result.properties, ...expanded.properties }, required: [...new Set([...(result.required ?? []), ...(expanded.required ?? [])])] };
  }
  return result;
}
const source = path.join(directory, 'openapi.yaml');
const spec = load(source);
const operations = [];
for (const [route, original] of Object.entries(spec.paths)) {
  const [item, file] = resolve(original, source);
  for (const method of ['get', 'post', 'put', 'patch', 'delete']) {
    const operation = item[method];
    if (!operation) continue;
    const parameters = [...(item.parameters ?? []), ...(operation.parameters ?? [])].map(raw => {
      const [parameter, owner] = resolve(raw, file);
      return { name: parameter.name, location: parameter.in, required: Boolean(parameter.required), explode: parameter.explode !== false, schema: schema(parameter.schema, owner) };
    });
    const [body, bodyOwner] = resolve(operation.requestBody, file);
    const media = Object.entries(body?.content ?? {}).find(([name]) => name.includes('json'))?.[1];
    const bodySchema = schema(media?.schema, bodyOwner);
    if (['createCatalog', 'testConnection'].includes(operation.operationId)) {
      const provider = bodySchema.properties?.provider;
      if (provider?.enum) {
        const suggestions = [...provider.enum];
        delete provider.enum;
        provider.pattern = '^[a-z][a-z0-9-]{0,63}$';
        provider.maxLength = 64;
        provider['x-suggestions'] = suggestions;
      }
    }
    const serverOnly = route.endsWith('/credentials') || operation.operationId === 'getSecrets';
    operations.push({ id: operation.operationId, category: path.basename(file, '.yaml'), method: method.toUpperCase(), path: route, summary: operation.summary ?? operation.operationId, parameters, bodySchema, bodyRequired: Boolean(body?.required), readOnly: method === 'get', available: !serverOnly, restriction: serverOnly ? 'SERVER_ONLY_CREDENTIALS' : '' });
  }
}
const ids = operations.map(o => o.id);
if (ids.some(id => !id) || new Set(ids).size !== ids.length) throw new Error('Missing or duplicate operation id');
const manifest = { version: spec.info.version, source: 'https://github.com/lsyulong/gravitino/tree/f3fe94d14c400f99683478638a7df3bd44324221/docs/open-api', sourceSha256: crypto.createHash('sha256').update(fs.readFileSync(source)).digest('hex'), operations };
const output = path.join(root, 'plugins/catalogx-gravitino-solon-plugin/src/main/resources/gravitino-operations.json');
const contents = JSON.stringify(manifest, null, 2) + '\n';
if (process.argv.includes('--check')) {
  if (fs.readFileSync(output, 'utf8') !== contents) throw new Error('Gravitino operation manifest is stale');
} else fs.writeFileSync(output, contents);
console.log(`Gravitino ${manifest.version}: ${operations.length} operations; ${operations.filter(o => !o.available).length} server-only.`);
