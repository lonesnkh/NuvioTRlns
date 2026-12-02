const scopes = new Set(['progress', 'history', 'favorites', 'preferences', 'lists', 'addons', 'catalogs']);
const item = /^[a-zA-Z0-9][a-zA-Z0-9._:/-]{0,95}$/;
const operation = /^[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}$/i;

export function syncArguments(mode, data) {
  if (!data || (!scopes.has(data.scope) && !(mode === 'read' && data.scope === 'continue'))) return null;
  if (mode === 'read') {
    const after = data.after ?? '';
    const key = data.item ?? null;
    return (after === '' || (typeof after === 'string' && item.test(after))) &&
      (key === null || (typeof key === 'string' && item.test(key))) ?
      { p_scope: data.scope, p_after: after, p_item: key } : null;
  }
  if (typeof data.item !== 'string' || !item.test(data.item) || !Number.isInteger(data.base) ||
      data.base < (data.scope === 'progress' ? -1 : 0) || data.base >= 2147483647 ||
      typeof data.operation !== 'string' || !operation.test(data.operation) ||
      !Object.hasOwn(data, 'value') || (data.value !== null && (typeof data.value !== 'object' || Array.isArray(data.value)))) return null;
  return { p_scope: data.scope, p_item: data.item, p_base: data.base, p_operation: data.operation, p_value: data.value };
}
