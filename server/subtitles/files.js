import yauzl from 'yauzl';
import { FILE_LIMIT, hasEpisode, SubtitleError } from './transport.js';

const types = { srt: 'application/x-subrip', vtt: 'text/vtt', ass: 'text/x-ass', ssa: 'text/x-ssa' };

export function extension(name) {
  return /\.(srt|vtt|ass|ssa)$/i.exec(name ?? '')?.[1].toLowerCase();
}

function zipEntry(buffer, candidate, key, srtOnly) {
  return new Promise((resolve, reject) => {
    yauzl.fromBuffer(buffer, { lazyEntries: true, validateEntrySizes: true, autoClose: false }, (error, zip) => {
      if (error) { reject(new SubtitleError('archive-format')); return; }
      function stop(err) { zip.close(); reject(err); }
      zip.on('error', stop);
      if (zip.entryCount > 150) { stop(new SubtitleError('archive-limit')); return; }
      const entries = [];
      zip.on('entry', entry => {
        const ext = extension(entry.fileName);
        if (ext && (!srtOnly || ext === 'srt') && entry.uncompressedSize <= FILE_LIMIT &&
            !(entry.generalPurposeBitFlag & 1)) entries.push(entry);
        zip.readEntry();
      });
      // Keep the archive open until the selected file has been streamed.
      zip.on('end', () => {
        const exact = entries.filter(entry => hasEpisode(entry.fileName.split('/').at(-1), key));
        const candidates = key.type === 'tv' && (exact.length || candidate.requireEpisodeFile || entries.length > 1)
          ? exact : entries;
        const named = candidates.find(entry => entry.fileName.split('/').at(-1) === candidate.filename);
        const entry = named ?? (candidates.length === 1 ? candidates[0] : null);
        if (!entry) { stop(new SubtitleError('archive-ambiguous')); return; }
        zip.openReadStream(entry, async (error, stream) => {
          if (error) { stop(new SubtitleError('archive-format')); return; }
          try {
            let length = 0;
            const chunks = [];
            for await (const chunk of stream) {
              length += chunk.length;
              if (length > FILE_LIMIT) throw new SubtitleError('archive-limit');
              chunks.push(chunk);
            }
            resolve({ data: Buffer.concat(chunks, length), filename: entry.fileName });
          } catch (error) { reject(error); }
          finally { zip.close(); }
        });
      });
      zip.readEntry();
    });
  });
}

export async function subtitleFile(file, candidate, key) {
  if (file.data.subarray(0, 4).equals(Buffer.from([80, 75, 3, 4]))) {
    file = await zipEntry(file.data, candidate, key, file.srtOnly);
  } else if (candidate.requireEpisodeFile) {
    throw new SubtitleError('episode-unconfirmed');
  }
  let text;
  if (file.data[0] === 255 && file.data[1] === 254) {
    text = new TextDecoder('utf-16le').decode(file.data);
  } else {
    try { text = new TextDecoder('utf-8', { fatal: true }).decode(file.data); }
    catch { text = new TextDecoder('windows-1254').decode(file.data); }
  }
  const ext = /^WEBVTT(?:\s|$)/.test(text) && /-->/.test(text) ? 'vtt' :
    /^\[Script Info\]/im.test(text) && /^Dialogue:/im.test(text) ? (extension(file.filename) === 'ssa' ? 'ssa' : 'ass') :
    /^\d{1,3}:\d{2}:\d{2}[,.]\d{3}\s+-->\s+\d{1,3}:\d{2}:\d{2}[,.]\d{3}/m.test(text) ? 'srt' : null;
  if (!ext || /\x00/.test(text)) throw new SubtitleError('subtitle-format');
  return { content: text, type: types[ext] + '; charset=utf-8' };
}
