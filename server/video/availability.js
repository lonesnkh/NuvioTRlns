export function videoAvailability(status, contentType, latencyMs) {
  if ([405, 429, 501].includes(status)) return { status: 'unknown' };
  const mime = String(contentType ?? '').split(';')[0].trim();
  const media = !mime || /^(?:video\/|application\/(?:octet-stream|dash\+xml|vnd\.apple\.mpegurl|(?:x-)?mpegurl)$|(?:audio|text)\/(?:x-)?mpegurl$)/i.test(mime);
  return status >= 200 && status < 300 && media ? { status: 'ok', latencyMs } : { status: 'down' };
}
