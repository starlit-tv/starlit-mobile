import assert from 'node:assert/strict';
import test from 'node:test';
import { readFileSync } from 'node:fs';
import { versionCode, versionParts, nextVersion, compareVersions, validateRelease, validateIosVersion } from './release-policy.mjs';

const notes = '## Starlit 1.1.0\n\n### Improvements\n\n- More reliable account synchronization.\n\n## Starlit 1.0.48\n\n- Previous release.\n';
const properties = 'VERSION_NAME=1.1.0\nVERSION_CODE=10100\n';

test('stable semver and monotonic Android build code', () => {
  assert.deepEqual(versionParts('v1.1.0'), [1, 1, 0]);
  assert.equal(versionCode('1.0.48'), 10048);
  assert.equal(versionCode('1.1.0'), 10100);
  assert.equal(versionCode('2.0.0'), 20000);
  assert.throws(() => versionCode('1.100.0'), /at most 99/);
  assert.throws(() => versionParts('v1.01.0'), /stable/);
  assert.throws(() => versionParts('1.1.0-rc.1'), /stable/);
});

test('major, minor and patch bumps keep semantic meaning', () => {
  assert.equal(nextVersion('1.0.48', 'major'), '2.0.0');
  assert.equal(nextVersion('1.0.48', 'minor'), '1.1.0');
  assert.equal(nextVersion('1.0.48', 'patch'), '1.0.49');
  assert.equal(compareVersions('1.1.0', '1.0.48'), 1);
  assert.equal(compareVersions('v1.0.9', 'v1.0.48'), -1);
  assert.throws(() => nextVersion('1.0.48', 'breaking'), /must be/);
});

test('release checks enforce tag, version code, notes and increasing version', () => {
  assert.deepEqual(validateRelease({ properties, notes, tag: 'v1.1.0', existingTags: ['v1.0.48'] }),
    { version: '1.1.0', code: 10100 });
  assert.throws(() => validateRelease({ properties, notes, tag: 'v1.0.49' }), /does not match/);
  assert.throws(() => validateRelease({ properties: properties.replace('10100', '10049'), notes, tag: 'v1.1.0' }), /VERSION_CODE/);
  assert.throws(() => validateRelease({ properties, notes, tag: 'v1.1.0', existingTags: ['v1.1.1'] }), /higher than/);
  assert.throws(() => validateRelease({ properties, notes: notes.replace('More reliable account synchronization.', 'TODO'), tag: 'v1.1.0' }), /placeholders/);
  assert.throws(() => validateRelease({ properties, notes: '## Starlit 1.0.48\n- Old.\n', tag: 'v1.1.0' }), /found 0/);
});


test('Android 2.0.0 advances the legacy build code', () => {
  assert.equal(versionCode('2.0.0'), 20000);
  assert.ok(versionCode('2.0.0') > versionCode('1.34.0'));
});

test('mobile versions must match across Android and iOS', () => {
  const expected = { version: '2.0.0', code: 20000 };
  validateIosVersion('MARKETING_VERSION=2.0.0\nCURRENT_PROJECT_VERSION=20000\n', expected);
  assert.throws(() => validateIosVersion('MARKETING_VERSION=2.0.0\nCURRENT_PROJECT_VERSION=138\n', expected), /must match/);
  assert.throws(() => validateIosVersion('MARKETING_VERSION=2.0.0\n', expected), /Expected one/);
});

test('Android builds use the isolated reusable signer and explicit publication', () => {
  const builder = readFileSync(new URL('./workflows/android-build-sign.yml', import.meta.url), 'utf8');
  const release = readFileSync(new URL('./workflows/android-release.yml', import.meta.url), 'utf8');
  assert.match(builder, /workflow_call:/);
  assert.match(builder, /repository: starlit-tv\/starlit-mobile/);
  assert.match(builder, /persist-credentials: false/);
  assert.ok(builder.includes('test "$actual" = "$RELEASE_SOURCE_SHA"'));
  assert.ok(builder.includes('test "$actual" = "$(git rev-parse origin/Dev)"'));
  const signing = builder.split('  sign:\n')[1];
  assert.ok(signing, 'signing must be a separate job');
  assert.doesNotMatch(signing, /actions\/checkout|gradlew|contents: write/);
  assert.ok(signing.includes('test "$actual" = "$expected"'));
  assert.ok(signing.includes('unsigned/SOURCE-COMMIT.txt'));
  assert.ok(signing.includes('path: release/*'));
  assert.doesNotMatch(builder, /gh release create/);
  assert.match(release, /workflow_dispatch:/);
  assert.doesNotMatch(release, /^  push:/m);
  assert.match(release, /uses: \.\/\.github\/workflows\/android-build-sign.yml/);
  assert.match(release, /needs: build-and-sign/);
  assert.ok(release.includes('test "$source" = "$(gh api "repos/$GITHUB_REPOSITORY/commits/$RELEASE_TAG" --jq .sha)"'));
});
