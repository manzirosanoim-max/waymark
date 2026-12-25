import { startRelay, DEFAULTS } from './relay.js';

const port = Number(process.env.PORT ?? DEFAULTS.port);
const host = process.env.HOST ?? DEFAULTS.host;
const maxConnectionsPerIp = Number(process.env.MAX_PER_IP ?? DEFAULTS.maxConnectionsPerIp);

const relay = startRelay({ port, host, maxConnectionsPerIp });
relay.ready.then(
  (p) => console.log(`Waymark relay listening on ws://${host}:${p}`),
  (e) => { console.error(`Cannot listen on ${host}:${port}: ${e.message}`); process.exit(1); },
);

for (const signal of ['SIGINT', 'SIGTERM']) {
  process.on(signal, () => relay.close().then(() => process.exit(0)));
}
