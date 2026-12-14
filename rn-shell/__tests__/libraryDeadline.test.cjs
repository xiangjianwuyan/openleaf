const {test} = require('node:test');
const assert = require('node:assert/strict');
const {withLibraryDeadline} = require('../src/libraryDeadline.ts');

test('a stalled shelf read ends in a retryable timeout', async () => {
  let finish;
  const stalled = new Promise(resolve => { finish = resolve; });
  await assert.rejects(withLibraryDeadline(stalled, 5), /超时/);
  finish('stale data');
  assert.deepEqual(await withLibraryDeadline(Promise.resolve({books: []}), 1000), {books: []});
});

test('a failed shelf read preserves its error', async () => {
  const error = new Error('database unavailable');
  await assert.rejects(withLibraryDeadline(Promise.reject(error), 1000), value => value === error);
});
