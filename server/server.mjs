/**
 * xtby 独立服务器版后端
 * 把 Cloudflare Worker 的 worker.js 直接跑在 Node.js 上：
 *   - D1  -> sql.js（SQLite，落盘到 data/db.sqlite）
 *   - R2  -> 本地文件（data/r2/）
 * 接口与 Cloudflare 版完全一致：/api/points/*、/points、/admin、/api/points/drivers*、/api/points/kernels*
 */
import http from 'node:http';
import fs from 'node:fs';
import path from 'node:path';
import fsp from 'node:fs/promises';
import crypto from 'node:crypto';
import initSqlJs from 'sql.js';

const ROOT = path.resolve(process.cwd());
const DATA_DIR = path.resolve(process.env.DATA_DIR || path.join(ROOT, 'data'));
const DB_FILE = path.join(DATA_DIR, 'db.sqlite');
const R2_DIR = path.join(DATA_DIR, 'r2');
await fsp.mkdir(R2_DIR, { recursive: true });

const SQL = await initSqlJs();
let db;
if (fs.existsSync(DB_FILE)) {
  db = new SQL.Database(await fsp.readFile(DB_FILE));
} else {
  db = new SQL.Database();
}

function persistNow() {
  try {
    const data = db.export();
    const tmp = DB_FILE + '.now.tmp';
    fs.writeFileSync(tmp, Buffer.from(data));
    fs.renameSync(tmp, DB_FILE);
  } catch (err) {
    console.error('database flush failed:', err.message);
  }
}

let persistTimer = null;
function persist() {
  if (persistTimer) return;
  persistTimer = setTimeout(async () => {
    persistTimer = null;
    try {
      const data = db.export();
      const tmp = DB_FILE + '.tmp';
      await fsp.writeFile(tmp, Buffer.from(data));
      await fsp.rename(tmp, DB_FILE);
    } catch (err) {
      console.error('database persist failed:', err.message);
    }
  }, 200);
}

class D1Stmt {
  constructor(sql, params = []) { this.sql = sql; this.params = params; }
  bind(...params) { return new D1Stmt(this.sql, params); }
  _select() {
    const stmt = db.prepare(this.sql);
    stmt.bind(this.params);
    const rows = [];
    while (stmt.step()) rows.push(stmt.getAsObject());
    stmt.free();
    return rows;
  }
  async first(column) {
    const rows = this._select();
    if (!rows.length) return null;
    return column ? rows[0][column] : rows[0];
  }
  async all() { return { results: this._select(), success: true }; }
  async run() {
    db.run(this.sql, this.params);
    const changes = db.getRowsModified();
    let lastId = 0;
    try { lastId = db.exec('SELECT last_insert_rowid() AS id')[0].values[0][0]; } catch {}
    persist();
    return { success: true, meta: { changes, last_row_id: lastId } };
  }
}
const DB = {
  prepare(sql) { return new D1Stmt(sql); },
  async batch(stmts) {
    db.run('BEGIN');
    try {
      const out = [];
      for (const s of stmts) out.push(await s.run());
      db.run('COMMIT');
      persist();
      return out;
    } catch (err) {
      db.run('ROLLBACK');
      throw err;
    }
  }
};

function safeKey(key) {
  const clean = String(key || '').replace(/\\/g, '/').replace(/^\/+/, '');
  if (!clean || clean.split('/').some(p => p === '..' || p === '.')) throw new Error('invalid R2 key');
  return clean;
}
function keyToPath(key) { return path.join(R2_DIR, safeKey(key)); }
async function metaOf(key) {
  try { return JSON.parse(await fsp.readFile(keyToPath(key) + '.meta.json', 'utf8')); } catch { return {}; }
}

const R2 = {
  async put(key, value, options = {}) {
    const file = keyToPath(key);
    await fsp.mkdir(path.dirname(file), { recursive: true });
    let buf;
    if (Buffer.isBuffer(value)) buf = value;
    else if (value instanceof Uint8Array) buf = Buffer.from(value);
    else if (value instanceof ArrayBuffer) buf = Buffer.from(value);
    else if (typeof value === 'string') buf = Buffer.from(value);
    else if (value?.getReader) buf = Buffer.from(await new Response(value).arrayBuffer());
    else if (value?.arrayBuffer) buf = Buffer.from(await value.arrayBuffer());
    else buf = Buffer.from(await new Response(value).arrayBuffer());
    await fsp.writeFile(file, buf);
    const meta = {
      size: buf.length,
      etag: crypto.createHash('md5').update(buf).digest('hex'),
      uploaded: new Date().toISOString(),
      httpMetadata: options.httpMetadata || { contentType: 'application/octet-stream' },
      customMetadata: options.customMetadata || {}
    };
    await fsp.writeFile(file + '.meta.json', JSON.stringify(meta));
    return { key, size: meta.size, etag: meta.etag, httpMetadata: meta.httpMetadata, customMetadata: meta.customMetadata };
  },
  async head(key) {
    try {
      const st = await fsp.stat(keyToPath(key));
      const meta = await metaOf(key);
      return {
        key, size: st.size, etag: meta.etag || '',
        uploaded: meta.uploaded || st.mtime.toISOString(),
        httpMetadata: meta.httpMetadata || {}, customMetadata: meta.customMetadata || {}
      };
    } catch { return null; }
  },
  async get(key) {
    try {
      const buf = await fsp.readFile(keyToPath(key));
      const meta = await metaOf(key);
      return {
        key, body: new Uint8Array(buf), size: buf.length,
        etag: meta.etag || '', uploaded: meta.uploaded || '',
        httpMetadata: meta.httpMetadata || {}, customMetadata: meta.customMetadata || {},
        arrayBuffer: async () => buf.buffer.slice(buf.byteOffset, buf.byteOffset + buf.byteLength),
        text: async () => buf.toString('utf8')
      };
    } catch { return null; }
  },
  async delete(key) {
    await fsp.rm(keyToPath(key), { force: true }).catch(() => {});
    await fsp.rm(keyToPath(key) + '.meta.json', { force: true }).catch(() => {});
  },
  async list(options = {}) {
    const prefix = String(options.prefix || '');
    const limit = Math.max(1, Math.min(1000, Number(options.limit || 1000)));
    const out = [];
    async function walk(dir, rel) {
      let entries = [];
      try { entries = await fsp.readdir(dir, { withFileTypes: true }); } catch { return; }
      for (const e of entries) {
        if (out.length >= limit) return;
        const childRel = rel ? rel + '/' + e.name : e.name;
        if (e.isDirectory()) await walk(path.join(dir, e.name), childRel);
        else if (!e.name.endsWith('.meta.json') && childRel.startsWith(prefix)) {
          const st = await fsp.stat(path.join(dir, e.name));
          const meta = await metaOf(childRel);
          out.push({ key: childRel, size: st.size, uploaded: meta.uploaded || st.mtime, etag: meta.etag || '', customMetadata: meta.customMetadata || {} });
        }
      }
    }
    await walk(R2_DIR, '');
    return { objects: out, truncated: false };
  }
};

const env = {
  ...process.env,
  DB,
  R2_BUCKET: R2,
  POINTS_ADMIN_TOKEN: process.env.POINTS_ADMIN_TOKEN || '',
  ACCESS_PASSWORD: process.env.ACCESS_PASSWORD || ''
};

const workerModule = await import('./worker.js');
const worker = workerModule.default;

process.on('SIGINT', () => { persistNow(); process.exit(0); });
process.on('SIGTERM', () => { persistNow(); process.exit(0); });

const PORT = Number(process.env.PORT || 8787);
const HOST = process.env.HOST || '0.0.0.0';

const server = http.createServer(async (req, res) => {
  try {
    const host = req.headers.host || `localhost:${PORT}`;
    const url = `http://${host}${req.url || '/'}`;
    const headers = new Headers();
    for (const [key, value] of Object.entries(req.headers)) {
      if (value === undefined) continue;
      headers.set(key, Array.isArray(value) ? value.join(',') : String(value));
    }
    let body;
    if (req.method !== 'GET' && req.method !== 'HEAD') {
      const chunks = [];
      for await (const chunk of req) chunks.push(chunk);
      body = Buffer.concat(chunks);
    }
    const request = new Request(url, {
      method: req.method,
      headers,
      body: body && body.length ? body : undefined,
      redirect: 'manual'
    });
    const response = await worker.fetch(request, env, { waitUntil() {}, passThroughOnException() {} });
    res.statusCode = response.status;
    const setCookies = typeof response.headers.getSetCookie === 'function' ? response.headers.getSetCookie() : [];
    response.headers.forEach((value, key) => {
      if (key.toLowerCase() === 'set-cookie') return;
      res.setHeader(key, value);
    });
    for (const cookie of setCookies) {
      const prev = res.getHeader('Set-Cookie');
      res.setHeader('Set-Cookie', prev ? [].concat(prev, cookie) : cookie);
    }
    if (req.method === 'HEAD') { res.end(); return; }
    const buf = Buffer.from(await response.arrayBuffer());
    res.end(buf);
  } catch (err) {
    console.error('request failed:', err);
    if (!res.headersSent) res.statusCode = 500;
    res.end('Internal Server Error');
  }
});

server.listen(PORT, HOST, () => {
  console.log(`xtby server listening on http://${HOST}:${PORT}`);
  console.log(`data dir: ${DATA_DIR}`);
  if (!env.POINTS_ADMIN_TOKEN) console.warn('WARN: POINTS_ADMIN_TOKEN 未设置，后台无法登录（请设置环境变量）');
});
