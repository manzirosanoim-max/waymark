const UUID_RE = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/;
export const PING_TYPES = new Set(['NORMAL', 'ENEMY', 'LOOT', 'GATHER']);
export const LIMIT_XZ = 30_000_000;

export function str(value, max) {
  if (typeof value !== 'string') return null;
  // Strip control characters and Minecraft formatting codes.
  const clean = value.replace(/[\u0000-\u001f\u007f\u00a7]/g, '').trim();
  return clean.length <= max ? clean : clean.slice(0, max);
}

export function uuid(value) {
  if (typeof value !== 'string') return null;
  const v = value.toLowerCase();
  return UUID_RE.test(v) ? v : null;
}

function coord(value, limit) {
  return typeof value === 'number' && Number.isFinite(value) && Math.abs(value) <= limit ? value : null;
}

/** Returns a sanitized marker or null. Unknown fields are dropped. */
export function marker(raw) {
  if (!raw || typeof raw !== 'object') return null;
  const id = uuid(raw.id);
  const kind = raw.kind === 'ping' || raw.kind === 'waypoint' ? raw.kind : null;
  const x = coord(raw.x, LIMIT_XZ);
  const y = coord(raw.y, 100_000);
  const z = coord(raw.z, LIMIT_XZ);
  if (!id || !kind || x === null || y === null || z === null) return null;
  const out = { id, kind, x, y, z, name: str(raw.name ?? '', 48) ?? '' };
  if (kind === 'ping') {
    out.type = PING_TYPES.has(raw.type) ? raw.type : 'NORMAL';
    const ttl = Number.isFinite(raw.ttl) ? Math.round(raw.ttl) : 10;
    out.ttl = Math.min(60, Math.max(3, ttl));
    const entity = uuid(raw.entity);
    if (entity) out.entity = entity;
  }
  return out;
}
