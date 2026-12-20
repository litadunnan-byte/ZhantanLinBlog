import test from 'node:test'
import assert from 'node:assert/strict'
import { imageSize, applyImageWidth } from '../src/lib/imageWidth.ts'

test('仅解析说明末尾的正整数像素宽度', () => {
  for (const alt of ['图', '图|0', '图|-1', '图|80%', '图|320px', '图|320 说明']) {
    assert.deepEqual(imageSize(alt), { alt, width: undefined })
  }
  assert.deepEqual(imageSize('|240'), { alt: '', width: 240 })
})

test('阅读时只去掉最后的宽度标记，保留说明中的竖线', () => {
  const img = { alt: '夏|海岸|360' }
  applyImageWidth(img)
  assert.deepEqual(img, { alt: '夏|海岸', width: 360 })
})
