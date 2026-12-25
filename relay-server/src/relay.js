import { randomBytes, randomInt } from 'node:crypto';
import { WebSocketServer } from 'ws';
import { TokenBucket } from './ratelimit.js';
import * as v from './validate.js';

const PROTOCOL = 1;
const CODE_ALPHABET = 'ABCDEFGHJKLMNPQRSTUVWXYZ23456789';

export const DEFAULTS = {
  port: 8765,
  host: '127.0.0.1',
  maxPartySize: 16,
  maxPingsPerUser: 8,
  maxWaypointsPerUser: 64,
  maxConnectionsPerIp: 8,
  graceMs: 60_000,
  inviteMs: 120_000,
  heartbeatMs: 15_000,
  helloTimeoutMs: 10_000,
  maxBufferedBytes: 2 * 1024 * 1024,
};

export function startRelay(options = {}) {
  const cfg = { ...DEFAULTS, ...options };
  const users = new Map(); // uuid -> user (kept for graceMs after disconnect)
  const parties = new Map(); // code -> party
  const perIp = new Map();
  const wss = new WebSocketServer({ port: cfg.port, host: cfg.host, maxPayload: 8 * 1024 });

  const send = (ws, msg) => {
    if (!ws || ws.readyState !== ws.OPEN) return;
    if (ws.bufferedAmount > cfg.maxBufferedBytes) return ws.terminate(); // slow consumer
    ws.send(JSON.stringify(msg));
  };
  const toUser = (user, msg) => send(user.ws, msg);
  const error = (user, code, message) => toUser(user, { t: 'error', code, message });
  const contextKey = (user) => (user.server && user.dimension ? `${user.server}\n${user.dimension}` : null);

  function partyState(party) {
    for (const member of party.members.values()) {
      toUser(member, {
        t: 'party.state',
        party: {
          code: party.code,
          leader: party.leader,
          members: [...party.members.values()].map((m) => ({
            uuid: m.uuid,
            name: m.name,
            online: m.ws !== null,
            sameContext: contextKey(m) !== null && contextKey(m) === contextKey(member),
          })),
        },
      });
    }
  }

  function liveMarkers(party, key) {
    const now = Date.now();
    const out = [];
    for (const [id, m] of party.markers) {
      if (m.expires && m.expires <= now) {
        party.markers.delete(id);
        continue;
      }
      if (m.context !== key) continue;
      const data = { ...m.data, owner: m.owner, ownerName: m.ownerName };
      if (m.expires) data.remaining = m.expires - now;
      out.push(data);
    }
    return out;
  }

  function sync(user) {
    const party = user.party;
    const key = contextKey(user);
    toUser(user, { t: 'marker.sync', markers: party && key ? liveMarkers(party, key) : [] });
  }

  function broadcast(party, key, msg, except) {
    for (const member of party.members.values()) {
      if (member !== except && contextKey(member) === key) toUser(member, msg);
    }
  }

  function dropMarker(party, id) {
    const m = party.markers.get(id);
    if (!m) return;
    party.markers.delete(id);
    broadcast(party, m.context, { t: 'marker.remove', id });
  }

  function newCode() {
    let code;
    do {
      code = Array.from({ length: 6 }, () => CODE_ALPHABET[randomInt(CODE_ALPHABET.length)]).join('');
    } while (parties.has(code));
    return code;
  }

  function leaveParty(user) {
    const party = user.party;
    if (!party) return;
    for (const [id, m] of party.markers) if (m.owner === user.uuid) dropMarker(party, id);
    party.members.delete(user.uuid);
    user.party = null;
    toUser(user, { t: 'party.state', party: null });
    sync(user);
    if (party.members.size === 0) {
      parties.delete(party.code);
      return;
    }
    if (party.leader === user.uuid) {
      const next = [...party.members.values()].find((m) => m.ws) ?? party.members.values().next().value;
      party.leader = next.uuid;
    }
    partyState(party);
  }

  function joinParty(user, party) {
    leaveParty(user);
    user.party = party;
    party.members.set(user.uuid, user);
    partyState(party);
    sync(user);
  }

  const handlers = {
    context(user, msg) {
      const server = msg.server === null ? null : v.str(msg.server, 128)?.toLowerCase() || null;
      const dimension = msg.dimension === null ? null : v.str(msg.dimension, 128) || null;
      if (server === user.server && dimension === user.dimension) return;
      user.server = server;
      user.dimension = dimension;
      if (user.party) partyState(user.party);
      sync(user);
    },

    'party.create'(user) {
      leaveParty(user);
      const party = { code: newCode(), leader: user.uuid, members: new Map(), markers: new Map(), banned: new Set() };
      parties.set(party.code, party);
      joinParty(user, party);
    },

    'party.join'(user, msg) {
      if (!user.joinBucket.take()) return error(user, 'rate_limited', 'Too many join attempts');
      const code = v.str(msg.code, 12)?.toUpperCase();
      const party = code ? parties.get(code) : undefined;
      if (!party || party.banned.has(user.uuid)) return error(user, 'bad_code', 'Unknown or closed invite code');
      if (party === user.party) return partyState(party);
      if (party.members.size >= cfg.maxPartySize) return error(user, 'party_full', 'Party is full');
      joinParty(user, party);
    },

    'party.leave'(user) {
      leaveParty(user);
    },

    'party.invite'(user, msg) {
      const party = user.party;
      if (!party) return error(user, 'no_party', 'You are not in a party');
      if (!user.inviteBucket.take()) return error(user, 'rate_limited', 'Too many invites');
      const raw = v.str(msg.target, 36)?.toLowerCase();
      if (!raw) return error(user, 'bad_request', 'Missing target');
      const target = users.get(raw) ?? [...users.values()].find((u) => u.name.toLowerCase() === raw);
      if (!target || !target.ws) return error(user, 'not_found', 'Player is not connected to this relay');
      if (target.party === party) return error(user, 'already_member', 'Player is already in the party');
      if (party.banned.has(target.uuid)) {
        if (party.leader !== user.uuid) return error(user, 'forbidden', 'Only the leader can invite a kicked player');
        party.banned.delete(target.uuid);
      }
      toUser(target, { t: 'party.invited', code: party.code, from: user.name, expiresIn: cfg.inviteMs });
      toUser(user, { t: 'info', code: 'invite_sent', message: target.name });
    },

    'party.kick'(user, msg) {
      const party = user.party;
      if (!party) return error(user, 'no_party', 'You are not in a party');
      if (party.leader !== user.uuid) return error(user, 'forbidden', 'Only the leader can kick');
      const target = party.members.get(v.uuid(msg.uuid));
      if (!target || target === user) return error(user, 'not_found', 'No such member');
      party.banned.add(target.uuid);
      parties.delete(party.code);
      party.code = newCode(); // the old code is now known to the kicked player
      parties.set(party.code, party);
      leaveParty(target);
      toUser(target, { t: 'info', code: 'kicked', message: '' });
    },

    'marker.add'(user, msg) {
      const data = v.marker(msg.marker);
      if (!data) return error(user, 'bad_request', 'Invalid marker');
      const party = user.party;
      const key = contextKey(user);
      if (!party || !key) return;
      const bucket = data.kind === 'ping' ? user.pingBucket : user.waypointBucket;
      if (!bucket.take()) return error(user, 'rate_limited', 'Slow down');
      const existing = party.markers.get(data.id);
      if (existing && existing.owner !== user.uuid) return error(user, 'forbidden', 'Marker belongs to another player');
      if (existing && existing.context !== key) dropMarker(party, data.id);

      if (!party.markers.has(data.id)) {
        const mine = [...party.markers].filter(([, m]) => m.owner === user.uuid && m.data.kind === data.kind);
        if (data.kind === 'ping') {
          while (mine.length >= cfg.maxPingsPerUser) dropMarker(party, mine.shift()[0]);
        } else if (mine.length >= cfg.maxWaypointsPerUser) {
          return error(user, 'limit', 'Too many shared waypoints');
        }
      }
      const expires = data.kind === 'ping' ? Date.now() + data.ttl * 1000 : 0;
      party.markers.set(data.id, { data, owner: user.uuid, ownerName: user.name, context: key, expires });
      const out = { ...data, owner: user.uuid, ownerName: user.name };
      if (expires) out.remaining = data.ttl * 1000;
      broadcast(party, key, { t: 'marker.add', marker: out }, user);
    },

    'marker.remove'(user, msg) {
      const party = user.party;
      const id = v.uuid(msg.id);
      if (!party || !id) return;
      const m = party.markers.get(id);
      if (!m) return;
      if (m.owner !== user.uuid && party.leader !== user.uuid) {
        return error(user, 'forbidden', 'Only the owner or leader can remove this marker');
      }
      dropMarker(party, id);
    },
  };

  function hello(ws, msg) {
    const id = v.uuid(msg.uuid);
    const name = v.str(msg.name, 16);
    if (msg.v !== PROTOCOL || !id || !name || !/^[A-Za-z0-9_]{1,16}$/.test(name)) {
      send(ws, { t: 'error', code: 'bad_hello', message: 'Unsupported protocol or invalid identity' });
      ws.close(1008, 'bad hello');
      return null;
    }
    let user = users.get(id);
    // A UUID is self-claimed, so an active (or recently active) session is
    // protected by the resume token issued to whoever connected first.
    if (user && msg.token !== user.token) {
      send(ws, { t: 'error', code: 'uuid_in_use', message: 'This UUID already has a session, retry later' });
      ws.close(1008, 'uuid in use');
      return null;
    }
    if (user) {
      clearTimeout(user.graceTimer);
      const old = user.ws;
      user.ws = ws;
      old?.terminate();
      user.name = name;
      user.server = null;
      user.dimension = null;
    } else {
      user = {
        uuid: id, name, ws, party: null, server: null, dimension: null,
        token: randomBytes(18).toString('base64url'),
        graceTimer: null,
        bucket: new TokenBucket(100, 20),
        pingBucket: new TokenBucket(6, 2),
        waypointBucket: new TokenBucket(70, 2),
        joinBucket: new TokenBucket(5, 0.2),
        inviteBucket: new TokenBucket(5, 0.5),
      };
      users.set(id, user);
    }
    send(ws, { t: 'welcome', v: PROTOCOL, token: user.token });
    if (user.party) partyState(user.party);
    else send(ws, { t: 'party.state', party: null });
    return user;
  }

  function disconnected(user, ws) {
    if (user.ws !== ws) return; // already replaced by a newer connection
    user.ws = null;
    user.server = null;
    user.dimension = null;
    if (user.party) partyState(user.party);
    user.graceTimer = setTimeout(() => {
      leaveParty(user);
      users.delete(user.uuid);
    }, cfg.graceMs);
    user.graceTimer.unref();
  }

  wss.on('connection', (ws, req) => {
    const ip = req.socket.remoteAddress ?? '?';
    const count = (perIp.get(ip) ?? 0) + 1;
    perIp.set(ip, count);
    let user = null;
    let strikes = 0;
    ws.isAlive = true;
    ws.on('pong', () => { ws.isAlive = true; });
    ws.on('error', () => ws.terminate());
    const helloTimer = setTimeout(() => ws.close(1008, 'hello timeout'), cfg.helloTimeoutMs);
    ws.on('close', () => {
      clearTimeout(helloTimer);
      const left = perIp.get(ip) - 1;
      if (left > 0) perIp.set(ip, left);
      else perIp.delete(ip);
      if (user) disconnected(user, ws);
    });
    if (count > cfg.maxConnectionsPerIp) return ws.close(1013, 'too many connections');

    ws.on('message', (raw, isBinary) => {
      if (ws.readyState !== ws.OPEN) return;
      let msg;
      try {
        if (isBinary) throw new Error('binary');
        msg = JSON.parse(raw.toString('utf8'));
        if (!msg || typeof msg.t !== 'string') throw new Error('shape');
      } catch {
        if (++strikes > 3) ws.close(1008, 'bad messages');
        return;
      }
      try {
        if (!user) {
          if (msg.t !== 'hello') return ws.close(1008, 'hello first');
          user = hello(ws, msg);
          if (user) clearTimeout(helloTimer);
          return;
        }
        if (user.ws !== ws) return;
        if (!user.bucket.take()) {
          if (++strikes > 50) ws.close(1008, 'flooding');
          return error(user, 'rate_limited', 'Too many messages');
        }
        if (Object.hasOwn(handlers, msg.t)) handlers[msg.t](user, msg);
        else error(user, 'bad_request', 'Unknown message type');
      } catch (e) {
        console.error('handler failed:', e);
      }
    });
  });

  const heartbeat = setInterval(() => {
    for (const ws of wss.clients) {
      if (!ws.isAlive) {
        ws.terminate();
        continue;
      }
      ws.isAlive = false;
      ws.ping();
    }
  }, cfg.heartbeatMs);

  return {
    wss,
    ready: new Promise((resolve, reject) => {
      wss.once('listening', () => resolve(wss.address().port));
      wss.once('error', reject);
    }),
    close: () => new Promise((resolve) => {
      clearInterval(heartbeat);
      for (const user of users.values()) clearTimeout(user.graceTimer);
      for (const ws of wss.clients) ws.terminate();
      users.clear();
      parties.clear();
      wss.close(() => resolve());
    }),
  };
}
