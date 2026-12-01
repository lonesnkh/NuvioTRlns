import { randomUUID } from 'node:crypto';
import { readFile, mkdir, rename, rm, writeFile } from 'node:fs/promises';
import { dirname } from 'node:path';
import { EMPTY_CATALOG } from './model.js';

export async function readJson(path, fallback) {
  try { return JSON.parse(await readFile(path, 'utf8')); }
  catch (error) {
    if (error.code === 'ENOENT' && fallback !== undefined) return fallback;
    throw error;
  }
}

export async function writeJson(path, value) {
  await mkdir(dirname(path), { recursive: true });
  const temp = path + '.' + randomUUID() + '.tmp';
  try {
    await writeFile(temp, JSON.stringify(value, null, 2) + '\n', { flag: 'wx', mode: 0o600 });
    await rename(temp, path);
  } finally {
    await rm(temp, { force: true });
  }
}

export async function openState(path) {
  let state = await readJson(path, { sources: [], health: {}, catalog: EMPTY_CATALOG });
  let pending = Promise.resolve();
  return {
    read: () => state,
    change(operation) {
      const task = pending.then(async () => {
        const next = await operation(state);
        await writeJson(path, next);
        state = next;
        return state;
      });
      pending = task.catch(() => {});
      return task;
    }
  };
}
