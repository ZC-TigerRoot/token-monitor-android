// @ts-check
// Run a real, loopback-only upstream Hub with artificial records. No account or network credentials needed.
const path = require('node:path');
const fs = require('node:fs');
const assert = require('node:assert/strict');
const { pathToFileURL } = require('node:url');
const { createServer } = require('node:http');
const upstream = path.resolve(process.argv[2] || '../token-monitor');
const { createHub } = require(path.join(upstream, 'src/hub/server.js'));
const root = path.join(__dirname, '..', 'build', 'fixture');
fs.mkdirSync(root, { recursive: true });
const database = path.join(root, 'demo-' + process.pid + '.sqlite');
const hub = createHub({ port: 17329, host: '127.0.0.1', dataFile: database, secret: 'local-test-only' });

const iso = (minutes = 0) => new Date(Date.now() + minutes * 60_000).toISOString();
const period = (client, model, totalTokens, costUsd) => ({
  totalTokens, costUsd, clients: { [client]: totalTokens }, clientCosts: { [client]: costUsd },
  models: { [model]: totalTokens }, modelCosts: { [model]: costUsd },
  cacheReadTokens: Math.floor(totalTokens * .45), outputTokens: Math.floor(totalTokens * .18),
  capabilities: { tokenComponents: true }
});
function device(index) {
  const id = index ? 'studio' : 'notebook';
  const client = index ? 'claude' : 'codex';
  const model = index ? 'claude-sonnet-4-6' : 'gpt-5.4';
  const tokens = index ? 315470 : 924530;
  const cost = index ? 3.24 : 5.68;
  const daily = Array.from({ length: 38 }, (_, i) => {
    const date = new Date(Date.now() - (37 - i) * 86400_000).toISOString().slice(0, 10);
    // Deliberately lag today's live counters.
    const factor = i === 37 ? .5 : .45 + ((i * 5 + index) % 11) * .076;
    const values = { tokens: Math.floor(tokens * factor), cost: cost * factor };
    return { date, ...values, activeTimeMs: 3200000, perClient: { [client]: values }, perModel: { [model]: values } };
  });
  return {
    deviceId: id, hostname: index ? 'Studio' : 'MacBook Pro', osName: index ? 'Linux' : 'macOS',
    updatedAt: iso(), historyAvailable: true, today: {
      ...period(client, model, tokens, cost),
      sessions: {
        [client + ':demo-' + id]: {
          client, sessionId: 'demo-' + id, totalTokens: tokens, latestModel: model, lastUsedAt: iso(),
          turnEnded: false, ...(index ? {} : {waitingForInput: true}), models: { [model]: tokens }
        },
        [client + ':done-' + id]: {
          client, sessionId: 'done-' + id, lastUsedAt: iso(), turnEnded: true
        }
      }
    },
    month: period(client, model, tokens * 18, cost * 18),
    allTime: period(client, model, tokens * 150, cost * 150),
    limits: {
      updatedAt: iso(), refreshMs: 300000,
      providers: [
        { provider: 'codex', accountKey: 'sha256:' + 'a'.repeat(64), planLabel: 'Plus',
          status: 'ok', source: 'oauth', updatedAt: iso(index ? -2 : 0), windows: [
            { kind: 'session', windowMinutes: 300, usedPercent: index ? 70 : 27, resetsAt: iso(154) },
            { kind: 'weekly', usedPercent: 53, resetsAt: iso(3200) }
          ] },
        ...(index ? [{ provider: 'claude', accountKey: 'sha256:' + 'b'.repeat(64),
          status: 'ok', planLabel: 'Pro', updatedAt: iso(), windows: [
            { kind: 'session', windowMinutes: 300, usedPercent: 59, resetsAt: iso(70) },
            { kind: 'weekly', usedPercent: 68, resetsAt: iso(1024) }
          ] }] : [{ provider: 'deepseek', accountKey: 'sha256:' + 'c'.repeat(64), status: 'ok',
          updatedAt: iso(), windows: [], balance: { amount: 38.24, currency: 'CNY', todaySpend: 2.85 } }])
      ]
    },
    history: { daily, dailyTotals: daily.map(({date, tokens, cost}) => ({ date, tokens, cost })),
      monthly: [], summary: { activeDaysComplete: true } }
  };
}
// Exercise the real Worker routes without a deployment. Only the storage binding is in memory.
async function startWorker() {
  const { HubDO } = await import(pathToFileURL(path.join(upstream, 'worker/src/index.js')).href);
  const data = new Map();
  const worker = new HubDO({ storage: {
    async get(key) { return structuredClone(data.get(key)); },
    async put(key, value) { data.set(key, structuredClone(value)); },
    async delete(key) { data.delete(key); },
    async list({ prefix } = {}) {
      return new Map([...data].filter(([key]) => !prefix || key.startsWith(prefix)));
    }
  } }, { TOKEN_MONITOR_SECRET: 'local-test-only', PUBLIC_STATS_ENABLED: 'true' });
  for (const record of [device(0), device(1)]) {
    const response = await worker.fetch(new Request('https://fixture.invalid/api/ingest', {
      method: 'POST', headers: {authorization: 'Bearer local-test-only', 'content-type': 'application/json'},
      body: JSON.stringify(record)
    }));
    assert.equal(response.status, 200);
  }
  const server = createServer(async (req, res) => {
    try {
      if (req.method !== 'GET' || !['/api/stats','/api/public/stats','/api/history','/api/stats/stream'].includes(req.url)) {
        return res.writeHead(404).end();
      }
      const headers = req.headers.authorization ? { authorization: req.headers.authorization } : {};
      const controller = new AbortController();
      res.once('close', () => controller.abort());
      const response = await worker.fetch(new Request('https://fixture.invalid' + req.url, { headers, signal: controller.signal }));
      if (response.headers.get('content-type')?.startsWith('text/event-stream')) {
        res.writeHead(response.status, { 'Content-Type': 'text/event-stream' });
        for await (const chunk of response.body) res.write(chunk);
        return res.end();
      }
      res.writeHead(response.status, { 'Content-Type': 'application/json' }).end(await response.text());
    } catch {
      if (!res.headersSent) res.writeHead(500);
      res.end();
    }
  });
  await new Promise((resolve, reject) => {
    server.once('error', reject);
    server.listen(17330, '127.0.0.1', resolve);
  });
  return server;
}

async function run() {
  await hub.start();
  const seed = () => [device(0), device(1)].forEach(record => hub.ingest(record));
  seed();
  assert.equal(hub.getStats().periods.today.totalTokens, 1240000);
  assert.equal(hub.getStats().limits.providers.length, 3);
  assert.equal(hub.getHistory().daily.length, 38);
  const worker = await startWorker();
  console.log('Loopback fixtures ready on ports 17329 (Node) and 17330 (Worker).');
  const timer = setInterval(seed, 60000);
  const stop = async () => {
    clearInterval(timer);
    worker.close();
    await hub.stop();
    fs.rmSync(database, { force: true });
  };
  if (process.env.VERIFY_ANDROID === '1') {
    try {
      const { spawn } = require('node:child_process');
      const wrapper = process.platform === 'win32' ? 'gradlew.bat' : './gradlew';
      const code = await new Promise((resolve, reject) => {
        const child = spawn(wrapper, ['testStandardDebugUnitTest', 'testXiaomiDebugUnitTest', '--max-workers=2'], {
          cwd: path.dirname(__dirname), stdio: 'inherit',
          shell: process.platform === 'win32',
          env: { ...process.env, RUN_HUB_TEST: '1' }
        });
        child.once('error', reject);
        child.once('exit', resolve);
      });
      process.exitCode = code === 0 ? 0 : 1;
    } finally {
      await stop();
    }
  } else {
    process.once('SIGINT', stop);
    process.once('SIGTERM', stop);
  }
}
run().catch(async e => { console.error(e); await hub.stop(); process.exitCode = 1; });
