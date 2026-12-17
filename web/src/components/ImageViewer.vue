<script setup lang="ts">
import { ref, shallowRef } from 'vue'
const dialog = ref<HTMLDialogElement>()
const images = shallowRef<HTMLImageElement[]>([])
const index = ref(0)
const zoom = ref(1)
const x = ref(0)
const y = ref(0)

function change(step: number) {
  index.value = (index.value + step + images.value.length) % images.value.length
  zoom.value = 1
  x.value = y.value = 0
}
function open(image: HTMLImageElement, all: HTMLImageElement[]) {
  images.value = all
  index.value = all.indexOf(image)
  change(0)
  dialog.value?.showModal()
}
function drag(e: PointerEvent) {
  const el = e.target as HTMLElement
  el.setPointerCapture(e.pointerId)
  const dx = e.clientX - x.value
  const dy = e.clientY - y.value
  el.onpointermove = p => {
    x.value = p.clientX - dx
    y.value = p.clientY - dy
  }
  el.onlostpointercapture = () => el.onpointermove = null
}
function scale(delta: number) { zoom.value = Math.max(0.25, Math.min(8, zoom.value + delta)) }
async function fullscreen() {
  if (document.fullscreenElement) await document.exitFullscreen()
  else await document.documentElement.requestFullscreen()
}
function close() {
  if (document.fullscreenElement) document.exitFullscreen()
}
defineExpose({ open })
</script>
<template>
  <dialog ref="dialog" @close="close" @click.self="dialog?.close()" @keydown.left="change(-1)" @keydown.right="change(1)"
    @wheel.prevent="scale($event.deltaY > 0 ? -.25 : .25)" aria-label="查看图片">
    <template v-if="images[index]">
      <img :src="images[index].src" :alt="images[index].alt" draggable="false" @pointerdown="drag"
        :style="{ transform: 'translate('+x+'px,'+y+'px) scale('+zoom+')' }" />
      <div>
        <span>{{ images[index].title || images[index].alt }}</span>
        <button v-if="images.length > 1" @click="change(-1)">上一张</button>
        <button @click="scale(-.25)">−</button>
        <button @click="change(0)">{{ Math.round(zoom * 100) }}%</button>
        <button @click="scale(.25)">＋</button>
        <button v-if="images.length > 1" @click="change(1)">下一张</button>
        <a :href="images[index].src" target="_blank" rel="noopener">原图</a>
        <button @click="fullscreen()">全屏</button>
        <button @click="dialog?.close()">关闭</button>
      </div>
    </template>
  </dialog>
</template>
<style scoped>
dialog { background: #101010f5; color: white; border: none; padding: 0; width: 100vw; height: 100dvh; max-width: none; max-height: none; overflow: hidden; }
dialog[open] { display: grid; place-items: center; }
img { max-height: 82dvh; cursor: grab; touch-action: none; }
div { position: absolute; bottom: 0; background: #161616eb; width: 100%; display: flex; align-items: center; justify-content: center; gap: 12px; padding: 12px; flex-wrap: wrap; font-size: 14px; }
span { width: 100%; text-align: center; }
button { color: white; }
</style>
