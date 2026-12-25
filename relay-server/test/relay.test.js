import { test } from 'node:test';
import assert from 'node:assert/strict';
import { randomUUID } from 'node:crypto';
import WebSocket from 'ws';
import { startRelay } from '../src/relay.js';

async function client(port, name, uuid = randomUUID(), token) {
  const ws = new WebSocket(`ws://127.0.0.1:${port}`);
  const inbox = [];
  const waiters = [];
  ws.on('message', (d) => {
    inbox.push(JSON.parse(d));
    waiters.splice(0).forEach((w) => w());
  });
  await new Promise((r, j) => { ws.once('open', r); ws.once('error', j); });
  const api = {
    ws, uuid, inbox,
    send: (m) => ws.send(JSON.stringify(m)),
    async expect(type, pred = () => true) {
      const deadline = Date.now() + 2000;
      for (;;) {
        const i = inbox.findIndex((m) => m.t === type && pred(m));
        if (i >= 0) return inbox.splice(0, i + 1).at(-1);
        assert.ok(Date.now() < deadline, `timeout waiting for ${type}: ${JSON.stringify(inbox)}`);
        await new Promise((r) => { waiters.push(r); setTimeout(r, 50); });
      }
    },
    context(server = 'play.example.net', dimension = 'minecraft:overworld') {
      api.send({ t: 'context', server, dimension });
    },
  };
  api.send({ t: 'hello', v: 1, uuid, name, token });
  return api;
}

const ping = (over = {}) => ({ id: randomUUID(), kind: 'ping', type: 'ENEMY', x: 1, y: 64, z: 2, ttl: 10, ...over });
const settle = () => new Promise((r) => setTimeout(r, 120));

async function setup(t, opts) {
  const relay = startRelay({ port: 0, ...opts });
  const port = await relay.ready;
  t.after(() => relay.close());
  return port;
}

async function pair(port) {
  const a = await client(port, 'Alice');
  const b = await client(port, 'Bob');
  a.context();
  b.context();
  a.send({ t: 'party.create' });
  const { party } = await a.expect('party.state', (m) => m.party);
  b.send({ t: 'party.join', code: party.code });
  await b.expect('party.state', (m) => m.party?.members.length === 2);
  return { a, b, code: party.code };
}

test('party sync is limited to server and dimension', async (t) => {
  const port = await setup(t);
  const { a, b } = await pair(port);
  const p = ping();
  a.send({ t: 'marker.add', marker: p });
  const got = await b.expect('marker.add');
  assert.equal(got.marker.id, p.id);
  assert.equal(got.marker.ownerName, 'Alice');

  b.context('play.example.net', 'minecraft:the_nether');
  await b.expect('marker.sync', (m) => m.markers.length === 0);
  a.send({ t: 'marker.add', marker: ping() });
  await settle();
  assert.ok(!b.inbox.some((m) => m.t === 'marker.add'));

  b.context('other.example.net');
  await settle();
  assert.ok(!b.inbox.some((m) => m.t === 'marker.sync' && m.markers.length));
  b.context();
  await b.expect('marker.sync', (m) => m.markers.length === 2);
});

test('outsiders receive nothing', async (t) => {
  const port = await setup(t);
  const { a } = await pair(port);
  const c = await client(port, 'Carol');
  c.context();
  await settle();
  c.inbox.length = 0;
  a.send({ t: 'marker.add', marker: ping() });
  await settle();
  assert.deepEqual(c.inbox, []);
});

test('permissions: kick and remove', async (t) => {
  const port = await setup(t);
  const { a, b, code } = await pair(port);
  b.send({ t: 'party.kick', uuid: a.uuid });
  await b.expect('error', (m) => m.code === 'forbidden');
  const p = ping();
  a.send({ t: 'marker.add', marker: p });
  await b.expect('marker.add');
  b.send({ t: 'marker.remove', id: p.id });
  await b.expect('error', (m) => m.code === 'forbidden');
  b.send({ t: 'marker.add', marker: { ...p, x: 999 } });
  await b.expect('error', (m) => m.code === 'forbidden');

  a.send({ t: 'party.kick', uuid: b.uuid });
  await b.expect('info', (m) => m.code === 'kicked');
  b.send({ t: 'party.join', code });
  await b.expect('error', (m) => m.code === 'bad_code');
});

test('invite by nick, leader handover on leave', async (t) => {
  const port = await setup(t);
  const a = await client(port, 'Alice');
  const b = await client(port, 'Bob');
  await b.expect('welcome');
  a.send({ t: 'party.create' });
  a.send({ t: 'party.invite', target: 'bob' });
  const invite = await b.expect('party.invited');
  b.send({ t: 'party.join', code: invite.code });
  await b.expect('party.state', (m) => m.party?.members.length === 2);
  a.send({ t: 'party.leave' });
  await b.expect('party.state', (m) => m.party?.leader === b.uuid);
});

test('ping rate limit and input validation', async (t) => {
  const port = await setup(t);
  const { a } = await pair(port);
  for (let i = 0; i < 12; i++) a.send({ t: 'marker.add', marker: ping() });
  await a.expect('error', (m) => m.code === 'rate_limited');
  a.send({ t: 'marker.add', marker: ping({ x: 1e12 }) });
  await a.expect('error', (m) => m.code === 'bad_request');
  a.send({ t: 'toString' });
  await a.expect('error', (m) => m.code === 'bad_request');
});

test('uuid cannot be hijacked; token resumes the party', async (t) => {
  const port = await setup(t);
  const a = await client(port, 'Alice');
  const { token } = await a.expect('welcome');
  a.send({ t: 'party.create' });
  const { party } = await a.expect('party.state', (m) => m.party);
  const thief = await client(port, 'Alice', a.uuid);
  await thief.expect('error', (m) => m.code === 'uuid_in_use');
  a.ws.terminate();
  await settle();
  const again = await client(port, 'Alice', a.uuid, token);
  await again.expect('party.state', (m) => m.party?.code === party.code);
});

test('grace period removes a member and their markers', async (t) => {
  const port = await setup(t, { graceMs: 100 });
  const { a, b } = await pair(port);
  const p = ping({ ttl: 60 });
  a.send({ t: 'marker.add', marker: p });
  await b.expect('marker.add');
  a.ws.close();
  await b.expect('marker.remove', (m) => m.id === p.id);
  await b.expect('party.state', (m) => m.party?.members.length === 1 && m.party.leader === b.uuid);
});
