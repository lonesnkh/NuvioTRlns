export function untilAborted(promise, signal) {
  if (!signal) return Promise.resolve(promise);
  return new Promise((resolve, reject) => {
    const abort = () => reject(signal.reason);
    const finish = callback => value => {
      signal.removeEventListener('abort', abort);
      callback(value);
    };
    Promise.resolve(promise).then(finish(resolve), finish(reject));
    if (signal.aborted) abort();
    else signal.addEventListener('abort', abort, { once: true });
  });
}

// The callback confirms successful attachment. In a native player it should also wait for the
// player to report that the subtitle loaded, so a download alone does not mark it as selected.
export async function selectSubtitle(candidates, activate, { signal, maxAttempts = 3 } = {}) {
  let attempted = 0;
  for (const candidate of candidates) {
    signal?.throwIfAborted();
    if (attempted >= maxAttempts) break;
    attempted++;
    try {
      const value = await untilAborted(activate(candidate, { signal }), signal);
      signal?.throwIfAborted();
      if (value != null && value !== false) return { candidate, value, attempted };
    } catch {
      signal?.throwIfAborted();
    }
  }
  return null;
}
