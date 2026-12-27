// @ts-check
// Run a real, loopback-only upstream Hub with artificial records. No account or network credentials needed.
const path = require('node:path');
const fs = require('node:fs');
const assert = require('node:assert/strict');
const { pathToFileURL } = require('node:url');
const { createServer } = require('node:http');
const upstream = path.resolve(process.argv[2] || '../token-monitor');
const { createHub } = require(path.join(upstream, 'src/hub/server.js'));
const { hashKey } = require(path.join(upstream, 'src/shared/hashKey.js'));
const { codexAccountKey } = require(path.join(upstream, 'src/shared/providers/codex/auth.js'));
const codexKey = codexAccountKey('Member@Example.Org', 'WORK-01');
const { monthlyRollup } = require(path.join(upstream, 'src/shared/history.js'));
const { fixedRangeUploadPages } = require(path.join(upstream, 'src/shared/fixedRangeClient.js'));
const { projectPageUpload, projectUploadPages } = require(path.join(upstream, 'src/shared/projectPageClient.js'));
const root = path.join(__dirname, '..', 'build', 'fixture');
fs.mkdirSync(root, { recursive: true });
const database = path.join(root, 'demo-' + process.pid + '.sqlite');
const hub = createHub({ port: 17329, host: '127.0.0.1', dataFile: database, secret: 'local-test-only' });

const iso = (minutes = 0) => new Date(Date.now() + minutes * 60_000).toISOString();
const period = (client, model, totalTokens, costUsd) => ({
  totalTokens, costUsd, clients: { [client]: totalTokens }, clientCosts: { [client]: costUsd },
  models: { [model]: totalTokens }, modelCosts: { [model]: costUsd },
  cacheReadTokens: Math.floor(totalTokens * .45), outputTokens: Math.floor(totalTokens * .18),
  cacheWriteTokens: Math.floor(totalTokens * .05),
  clientModels: { [client]: { [model]: totalTokens } }, clientModelCosts: { [client]: { [model]: costUsd } },
  timedTokens: 9000, timedOutputTokens: 600, timedDurationMs: 10000,
  modelThroughput: { [model]: { timedTokens: 9000, timedOutputTokens: 600, timedDurationMs: 10000 } },
  capabilities: { tokenComponents: true, throughput: true }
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
    return { date, ...values, activeTimeMs: 3200000, messages: 7, perClient: { [client]: {...values, messages: 7} },
      perModel: { [model]: values }, ...(i >= 8 ? { outputTokens: 800, cacheWriteTokens: 200,
        cacheReadTokens: 1000, tokenComponentsAvailable: true } : {}) };
  });
  return {
    deviceId: id, hostname: index ? 'Studio' : 'MacBook Pro', osName: index ? 'Linux' : 'macOS',
    updatedAt: iso(), historyAvailable: true, agentVersion: '0.114.0', deviceKind: 'laptop',
    periodWindows: { today: { key: iso().slice(0,10), endsAt: iso(1440).slice(0,10) + 'T00:00:00Z' }, timeZone: 'UTC' },
    trackedClients: [client], clientStatus: { [client]: 'active' },
    today: {
      ...period(client, model, tokens, cost),
      sessions: {
        [client + ':demo-' + id]: {
          client, sessionId: 'demo-' + id, totalTokens: tokens, latestModel: model, lastUsedAt: iso(),
          startedAt: iso(-15), costUsd: cost, projectLabel: 'Workspace', contextTokens: 64000, contextWindow: 256000,
          reasoningEffort: 'high', messageCount: 7, timedDurationMs: 2000, timedOutputTokens: 100,
          outputTokens: 1200, inputTokens: tokens - 1800, cacheReadTokens: 500, cacheWriteTokens: 100,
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
        { provider: 'codex', accountKey: codexKey, planLabel: 'Plus',
          resetCredits: { availableCount: 2, nextExpiresAt: iso(2010) },
          status: 'ok', source: 'oauth', updatedAt: iso(index ? -2 : 0), windows: [
            { kind: 'session', windowMinutes: 300, usedPercent: index ? 70 : 27, resetsAt: iso(154) },
            { kind: 'weekly', usedPercent: 53, resetsAt: iso(3200) }
          ] },
        ...(index ? [{ provider: 'claude', accountKey: 'sha256:' + 'b'.repeat(64),
          status: 'ok', planLabel: 'Pro', updatedAt: iso(), windows: [
            { kind: 'session', windowMinutes: 300, usedPercent: 59, resetsAt: iso(70) },
            { kind: 'weekly', usedPercent: 68, resetsAt: iso(1024) }
          ] }] : [{ provider: 'deepseek', accountKey: hashKey('deepseek', 'example-only'), status: 'ok',
          updatedAt: iso(), windows: [], balance: { amount: 38.24, currency: 'CNY', todaySpend: 2.85 } }])
      ]
    },
    history: { daily, dailyTotals: daily.map(({date, tokens, cost}) => ({ date, tokens, cost })),
      monthly: monthlyRollup(daily), summary: { activeDaysComplete: true } }
  };
}

// Only this synthetic fixture writes. The Android client uses GET on every Hub route.
async function seed(send, base, initial = true) {
  async function put(route, body, method = 'PUT') {
    const response = await send(new Request(base + '/api/' + route, {
      method, headers: {authorization: 'Bearer local-test-only', 'content-type': 'application/json'},
      body: JSON.stringify(body)
    }));
    const result = await response.json();
    assert.equal(response.status, 200, route + ' failed: ' + JSON.stringify(result));
    return result;
  }
  for (const record of [device(0), device(1)]) {
    const {deviceId, today, allTime} = record;
    const projects = projectPageUpload({allTime: { projects: {
      workspace: { label: 'Workspace', tokens: allTime.totalTokens, costUsd: allTime.costUsd,
        clients: allTime.clients, models: allTime.models }
    }}});
    const wire = {...record, month: {...record.month, sessions: today.sessions},
      allTimeProjectsOmitted: true, allTimeProjectsRevision: projects.revision};
    const ack = await put('ingest', wire, 'POST');
    if (ack.allTimeProjectsRevision !== projects.revision) {
      for (const page of projectUploadPages(projects)) await put('all-time-projects?deviceId=' + deviceId, page);
    }
    const dailySessionPeriods = Object.fromEntries(record.history.daily.slice(-31).map(({date}, i) =>
      [date, i === 30 ? today : {totalTokens: 0}]));
    for (const page of fixedRangeUploadPages({...record, dailySessionPeriods})) {
      await put('fixed-ranges?deviceId=' + deviceId, page);
    }
  }
  if (initial) {
    await put('sync/settings/modelAliases', {baseRevision: 0, value: {
      modelAliases: {'alias-a': 'demo-model'}, modelAliasGrouping: 'duplicates'}});
    await put('sync/settings/customPricing', {baseRevision: 0, value: [{modelId: 'demo-model', inputPerM: 0, outputPerM: 2}]});
    await put('sync/settings/limitAccountPresentation', {baseRevision: 0, value: {
      codex: {labels: {[codexKey]: 'Work'}, order: [codexKey]}}});
    await put('v2/subscriptions', {baseUpdatedAt: '', subscriptions: [
      {provider: 'codex', bindingMode: 'none', planName: 'Plus', amountMinor: 2000, currency: 'USD',
        startDate: '2025-01-31', interval: 'month', autoRenew: true}]});
  }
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
  await seed(req => worker.fetch(req), 'https://fixture.invalid');
  const server = createServer(async (req, res) => {
    try {
      const route = req.url?.split('?')[0];
      if (req.method !== 'GET' || !['/api/stats','/api/public/stats','/api/history','/api/stats/stream',
        '/api/devices','/api/fixed-ranges','/api/all-time-projects','/api/health','/api/subscriptions','/api/sync/content',
        '/api/sync/settings/customPricing','/api/sync/settings/modelAliases','/api/sync/settings/limitAccountPresentation'].includes(route)) {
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
  const local = 'http://127.0.0.1:17329';
  await seed(fetch, local);
  assert.equal(hub.getStats().periods.today.totalTokens, 1240000);
  assert.equal(hub.getStats().limits.providers.length, 3);
  assert.equal(hub.getHistory().daily.length, 38);
  const worker = await startWorker();
  console.log('Loopback fixtures ready on ports 17329 (Node) and 17330 (Worker).');
  const timer = process.env.VERIFY_ANDROID === '1' ? undefined :
    setInterval(() => seed(fetch, local, false).catch(console.error), 60000);
  const stop = async () => {
    clearInterval(timer);
    worker.close();
    await hub.stop();
    fs.rmSync(database, { force: true });
  };
  if (process.env.VERIFY_ANDROID === '1') {
    try {
      const { spawn } = require('node:child_process');
      const windows = process.platform === 'win32';
      const wrapper = windows ? (process.env.ComSpec || 'cmd.exe') : './gradlew';
      const args = windows ? ['/d', '/c', 'gradlew.bat'] : [];
      args.push('testStandardDebugUnitTest', 'testXiaomiDebugUnitTest', '--max-workers=2');
      if (process.env.VERIFY_OFFLINE === '1') args.push('--offline', '--priority', 'low');
      const code = await new Promise((resolve, reject) => {
        const child = spawn(wrapper, args, {
          cwd: path.dirname(__dirname), stdio: 'inherit',
          windowsHide: true,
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
