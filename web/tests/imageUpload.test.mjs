import test from 'node:test'
import assert from 'node:assert/strict'
import { downloadImage } from '../src/lib/imageUpload.ts'

test('外链转存不携带登录凭据或来源地址', async t => {
  t.mock.method(globalThis, 'fetch', async (_, init) => {
    assert.equal(init.credentials, 'omit')
    assert.equal(init.referrerPolicy, 'no-referrer')
    assert.equal(init.mode, 'cors')
    return new Response('image', { headers: { 'Content-Type': 'image/webp' } })
  })
  const file = await downloadImage('https://example.org/image', new AbortController().signal)
  assert.equal(file.type, 'image/webp')
  assert.equal(await file.text(), 'image')
})

test('拒绝非图片及未声明长度的超限响应', async t => {
  const request = () => downloadImage('https://example.org/image', new AbortController().signal)
  const fetch = t.mock.method(globalThis, 'fetch', async () => new Response('html'))
  await assert.rejects(request, /仅支持/)
  fetch.mock.mockImplementation(async () => new Response(new Uint8Array(10 * 1024 * 1024 + 1),
    { headers: { 'Content-Type': 'image/png' } }))
  await assert.rejects(request, /10 MB/)
})
