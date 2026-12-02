import assert from 'node:assert/strict';
import { generateKeyPairSync, verify } from 'node:crypto';
import { test } from 'node:test';
import { signedRelease } from '../android-phone/sign-update.mjs';

test('Android manifest publisher creates the exact signed envelope read by the phone', () => {
  const { privateKey, publicKey } = generateKeyPairSync('ec', { namedCurve: 'prime256v1' });
  const now = 1_798_000_000;
  const metadata = { artifact: 'https://update.example.org/phone/4.apk', channel: 'https://update.example.org/phone.json',
    size: 999, sha256: '3'.repeat(64), versionCode: 4, expiresAt: now + 900 };
  const envelope = signedRelease(metadata, privateKey, now);
  const payload = Buffer.from(envelope.payload, 'base64');
  assert.equal(verify('sha256', payload, publicKey, Buffer.from(envelope.signature, 'base64')), true);
  assert.deepEqual(JSON.parse(payload), { schema: 1, package: 'org.nuviotrlns.phone', versionCode: 4,
    expiresAt: now + 900, apk: metadata.artifact, sha256: metadata.sha256, bytes: 999 });
  assert.throws(() => signedRelease({ ...metadata, artifact: 'https://elsewhere.example.org/phone.apk' }, privateKey, now));
  assert.throws(() => signedRelease({ ...metadata, expiresAt: now - 1 }, privateKey, now));
});
