<script setup lang="ts">
import { computed, nextTick, watch, onMounted, onUnmounted, ref, shallowReactive } from 'vue'
import { provide } from 'vue'
import { PanelRight, Search, Images } from 'lucide-vue-next'
import ImageLibrary from './ImageLibrary.vue'
import QuickPanel from './QuickPanel.vue'
import LibraryOutline from './LibraryOutline.vue'
import NoteProperties from './NoteProperties.vue'
import { indexBacklinks, noteResolver } from '../lib/backlinks'
import { Trash2, History, Star, ChevronRight, FileText, CircleUserRound, X, PanelLeft, List, RefreshCw, ArrowLeft, LogOut, Library, FolderPlus, Folder, Lock, Globe, Maximize2, Minimize2, PenLine, Settings } from 'lucide-vue-next'
import { buildTree as categoryTree, categoryPath, includesCategory, type Branch as Category } from '../lib/catalog'
import NotePreview from './NotePreview.vue'
import LibraryTrash from './LibraryTrash.vue'
import DraftEditor from './DraftEditor.vue'
import { createDraftCache, type LocalDraft } from '../lib/draftCache'
import FacetManager from './FacetManager.vue'
import { owner } from '../lib/profile'
import { imageOptions } from '../lib/imageUpload'

const props = defineProps<{ accountId: number, admin: boolean, review: boolean, name: string, pending: boolean, error: string }>()
defineEmits(['logout'])
type Note = { category: string, tags: string[], source: string, title: string, updated: string, modifiedAt: number, visibility: 'PUBLIC' | 'PRIVATE', excerpt: string, body: string, cover?: string }
const views = { title: '纯标题', status: '时间状态', excerpt: '含摘要' }
const view = ref<keyof typeof views>('status')
const notes = ref<Note[]>([])
const busy = ref(true)
const failed = ref(false)
const folder = ref('')
const scope = ref('')
const recent = ref<string[]>([])
const favorites = ref(new Set<string>())
const syncError = ref(false)
const saving = ref(false)
let queue = Promise.resolve()
function sync(change?: { source: string, favorite?: boolean }) {
  queue = queue.then(async () => {
    if (controller.signal.aborted) return
    try {
      const response = await fetch('/api/library/activity', {
        method: change ? 'POST' : 'GET',
        cache: 'no-store',
        headers: { 'Content-Type': 'application/json', 'X-Blog-Request': '1' },
        body: change ? JSON.stringify(change) : undefined,
        signal: controller.signal,
        keepalive: !!change,
      })
      if (!response.ok) throw new Error()
      const data: { recent: string[], favorites: string[] } = await response.json()
      recent.value = data.recent.filter(path => bySource.value.has(path))
      favorites.value = new Set(data.favorites.filter(path => bySource.value.has(path)))
      syncError.value = false
    } catch {
      syncError.value = true
    }
  })
  return queue
}
async function toggleFavorite(path: string) {
  saving.value = true
  await sync({ source: path, favorite: !favorites.value.has(path) })
  saving.value = false
}
const query = ref('')
const selected = ref('')
const fileFocus = ref(false)
const highlightFile = computed(() => fileFocus.value && showFiles.value && !!selected.value)
const nav = ref(!matchMedia('(max-width: 900px)').matches)
const list = ref(true)
const focus = ref(false)
const outline = ref(false)
const filters = [
  { key: '', name: '全部文章', icon: Library },
  { key: 'recent', name: '最近打开', icon: History },
  { key: 'edited', name: '最近编辑', icon: PenLine },
  { key: 'favorites', name: '收藏', icon: Star },
  { key: 'PRIVATE', name: '私人笔记', icon: Lock },
  { key: 'PUBLIC', name: '公开文章', icon: Globe },
]
function directory(note: Note) {
  return note.source.slice(0, note.source.lastIndexOf('/') + 1) || '/'
}
const showFiles = ref(true)
const unfolded = ref(new Set<string>())
type Branch = { path: string, name: string, children: Map<string, Branch>, files: Note[] }
const directories = ref<string[]>([])
const creatingIn = ref('')
const folderName = ref('')
const folderError = ref('')
const creating = ref(false)
const newMenu = ref('')
const menuPosition = ref({})
function closeNewMenu() {
  newMenu.value = ''
}
function toggleNewMenu(path: string, event: MouseEvent) {
  const rect = (event.currentTarget as HTMLElement).getBoundingClientRect()
  const below = window.innerHeight - rect.bottom
  menuPosition.value = {
    right: window.innerWidth - rect.right + 'px',
    ...(below < 100 && rect.top > below
      ? { bottom: window.innerHeight - rect.top + 4 + 'px' }
      : { top: rect.bottom + 4 + 'px' }),
  }
  newMenu.value = newMenu.value === path ? '' : path
}
function dismissNewMenu() {
  document.querySelector<HTMLButtonElement>('.add-note[aria-expanded=true]')?.focus()
  newMenu.value = ''
}
async function beginFolder(path: string) {
  if (creating.value) return
  creatingIn.value = path
  folderName.value = folderError.value = ''
  unfolded.value.add(path)
  await nextTick()
  document.querySelector<HTMLInputElement>('.new-folder input')?.focus()
}
async function createFolder() {
  if (creating.value || !folderName.value.trim()) return
  creating.value = true
  folderError.value = ''
  try {
    const response = await fetch('/api/library/folders', {
      method: 'POST', headers: { 'Content-Type': 'application/json', 'X-Blog-Request': '1' },
      body: JSON.stringify({ parent: creatingIn.value, name: folderName.value.trim() }),
    })
    if (!response.ok) {
      folderError.value = response.status === 409 ? '名称已存在，请换个名字。'
        : response.status === 400 ? '名称无效，请检查特殊字符。' : '创建失败，请检查目录和登录状态。'
      return
    }
    const path = await response.text()
    changes++
    directories.value.push(path)
    if (crypto.subtle) folderIds.set(...await identify(path))
    creatingIn.value = ''
    filter('', path)
    await nextTick()
    document.querySelector('.entry .folder-name[aria-pressed=true]')?.scrollIntoView({ block: 'nearest' })
  } catch {
    folderError.value = '无法确认结果，请刷新目录。'
  } finally {
    creating.value = false
  }
}
function buildTree(items: Note[], folders: string[]) {
  const root: Branch = { path: '/', name: '根目录', children: new Map(), files: [] }
  const branches = new Map([['/', root]])
  function ensure(source: string) {
    let node = root
    let path = ''
    for (const name of source.split('/').slice(0, -1)) {
      path += name + '/'
      if (!node.children.has(name)) {
        const child: Branch = { path, name, children: new Map(), files: [] }
        node.children.set(name, child)
        branches.set(path, child)
      }
      node = node.children.get(name)!
    }
    return node
  }
  for (const path of folders) ensure(path)
  for (const note of items) ensure(note.source).files.push(note)
  return branches
}
const branches = computed(() => buildTree(notes.value, directories.value))
const rows = computed(() => {
  const visible: { node: Branch, depth: number, file?: Note }[] = []
  function visit(node: Branch, depth: number) {
    visible.push({ node, depth })
    if (!unfolded.value.has(node.path)) return
    const children = [...node.children.values()].sort((a, b) => a.name.localeCompare(b.name, 'zh-CN'))
    for (const child of children) visit(child, depth + 1)
    if (showFiles.value) {
      for (const file of node.files) visible.push({ node, depth: depth + 1, file })
    }
  }
  visit(branches.value.get('/')!, 0)
  return visible
})
function toggle(path: string) {
  if (!unfolded.value.delete(path)) unfolded.value.add(path)
  save()
}
let folderIds = new Map<string, string>()
const edited = computed(() => [...notes.value]
  .sort((a, b) => b.modifiedAt - a.modifiedAt || a.source.localeCompare(b.source))
  .slice(0, 50))
const editTime = new Intl.DateTimeFormat('zh-CN', { dateStyle: 'medium', timeStyle: 'short' })
function collection(key: string) {
  if (key === 'edited') return edited.value
  if (key === 'recent') return recent.value.map(path => bySource.value.get(path)).filter((n): n is Note => !!n)
  if (key === 'favorites') return notes.value.filter(n => favorites.value.has(n.source))
  return key ? notes.value.filter(n => n.visibility === key) : notes.value
}
const category = ref('')
const tag = ref('')
const expandedCategories = ref(new Set<string>())
const categories = computed(() => categoryTree(notes.value.map(n => ({ category: n.category ?? '' }))))
const categoryRows = computed(() => {
  const items: { node: Category, depth: number }[] = []
  function visit(nodes: Map<string, Category>, depth: number) {
    for (const node of nodes.values()) {
      items.push({ node, depth })
      if (expandedCategories.value.has(node.path)) visit(node.children, depth + 1)
    }
  }
  visit(categories.value, 0)
  return items
})
function toggleCategory(path: string) {
  if (!expandedCategories.value.delete(path)) expandedCategories.value.add(path)
}
const tagCounts = computed(() => {
  const counts = new Map<string, number>()
  for (const note of notes.value) {
    for (const name of new Set(note.tags ?? [])) counts.set(name, (counts.get(name) ?? 0) + 1)
  }
  return [...counts].sort(([a, x], [b, y]) => y - x || a.localeCompare(b, 'zh-CN'))
})
function selectFacet(kind: 'category' | 'tag', value: string) {
  const target = kind === 'category' ? category : tag
  const next = target.value === value ? '' : value
  filter('')
  target.value = next
}
const results = computed(() => collection(scope.value).filter(n =>
  (!category.value || includesCategory(categoryPath(n.category ?? ''), category.value)) &&
  (!tag.value || n.tags?.includes(tag.value)) &&
  (!folder.value || directory(n) === folder.value) &&
  (n.title + ' ' + n.source).toLowerCase().includes(query.value.trim().toLowerCase())))
const bySource = computed(() => new Map(notes.value.map(note => [note.source, note])))
const active = computed(() => bySource.value.get(selected.value))
const tabs = ref<string[]>([])
const reader = ref<HTMLElement>()
const strip = ref<HTMLElement>()
const positions = new Map<string, number>()
const storageKey = props.admin ? 'library.tabs.v1' : 'library.tabs.v1.' + props.accountId
const layoutKey = storageKey + '.layout'
function restoreLayout() {
  try {
    const saved = JSON.parse(localStorage.getItem(layoutKey) ?? 'null')
    if (!saved) return false
    if (typeof saved.nav === 'boolean') nav.value = saved.nav
    if (typeof saved.list === 'boolean') list.value = saved.list
    if (typeof saved.outline === 'boolean') outline.value = saved.outline
    if (typeof saved.focus === 'boolean') focus.value = saved.focus
    return true
  } catch {
    return false
  }
}
const hasLayout = restoreLayout()
watch([nav, list, outline, focus], ([nav, list, outline, focus]) => {
  try {
    localStorage.setItem(layoutKey, JSON.stringify({ nav, list, outline, focus }))
  } catch {
    // 本地存储不可用时，仍允许在当前页面切换侧栏。
  }
}, { flush: 'sync' })
let ids = new Map<string, string>()
type Panel = 'outline' | 'properties' | 'links'
const panels = shallowReactive(new Map<string, Panel>())
const yamlViews = shallowReactive(new Set<string>())
const showYaml = computed({
  get: () => yamlViews.has(selected.value),
  set(value: boolean) {
    if (value) yamlViews.add(selected.value)
    else yamlViews.delete(selected.value)
    save()
  },
})
const panel = computed<Panel>({
  get: () => panels.get(selected.value) ?? 'outline',
  set(value) {
    if (value === 'outline') panels.delete(selected.value)
    else panels.set(selected.value, value)
    save()
  },
})
function movePanel(from: string, to: string) {
  if (from === to) return
  if (yamlViews.delete(from)) yamlViews.add(to)
  const value = panels.get(from)
  if (value) {
    panels.delete(from)
    panels.set(to, value)
  }
}
let initialized = false
let timer: number | undefined

async function identify(source: string): Promise<[string, string]> {
  const bytes = await crypto.subtle.digest('SHA-256', new TextEncoder().encode(source))
  return [source, btoa(String.fromCharCode(...new Uint8Array(bytes)))]
}

function restore() {
  try {
    const saved = JSON.parse(localStorage.getItem(storageKey) ?? 'null')
    if (!Array.isArray(saved?.tabs)) return false
    fileFocus.value = saved.fileFocus === true
    showFiles.value = saved.showFiles !== false
    if (saved.view === 'title' || saved.view === 'excerpt') view.value = saved.view
    if (Array.isArray(saved.expanded)) {
      const restored = new Set(saved.expanded)
      for (const [path, id] of folderIds) {
        if (restored.has(id)) unfolded.value.add(path)
        else unfolded.value.delete(path)
        if (saved.folder === id) folder.value = path
      }
    }
    const paths = new Map(Array.from(ids, ([path, id]) => [id, path]))
    if (Array.isArray(saved.yamlViews)) {
      for (const id of saved.yamlViews) {
        const path = paths.get(id)
        if (path) yamlViews.add(path)
      }
    }
    for (const [id, value] of Object.entries(saved.panels ?? {})) {
      const path = paths.get(id)
      if (path && (value === 'properties' || value === 'links')) panels.set(path, value)
    }
    if (!folder.value && filters.some(f => f.key === saved.scope)) scope.value = saved.scope
    for (const item of saved.tabs) {
      const path = paths.get(item?.id)
      if (!path || tabs.value.includes(path)) continue
      tabs.value.push(path)
      if (Number.isFinite(item.y)) positions.set(path, item.y)
    }
    selected.value = tabs.value.find(path => ids.get(path) === saved.current) ?? tabs.value[0] ?? ''
    return true
  } catch {
    return false
  }
}
function save() {
  clearTimeout(timer)
  if (!initialized || !ids.size) return
  try {
    localStorage.setItem(storageKey, JSON.stringify({
      fileFocus: fileFocus.value,
      showFiles: showFiles.value,
      view: view.value,
      scope: scope.value,
      expanded: [...unfolded.value].map(path => folderIds.get(path)),
      folder: folderIds.get(folder.value),
      current: ids.get(selected.value),
      yamlViews: [...yamlViews].map(path => ids.get(path)).filter(Boolean),
      panels: Object.fromEntries([...panels].filter(([path]) => ids.has(path)).map(([path, value]) => [ids.get(path), value])),
      tabs: tabs.value.filter(path => ids.has(path)).map(path => ({ id: ids.get(path), y: positions.get(path) ?? 0 })),
    }))
  } catch {
    // 禁用本地存储时仍可在当前页面切换标签。
  }
}
function remember(event: Event) {
  const element = event.currentTarget as HTMLElement
  if (element !== reader.value) return
  positions.set(selected.value, element.scrollTop)
  clearTimeout(timer)
  timer = window.setTimeout(save, 200)
}
watch(active, async note => {
  // NotePreview 在本轮 DOM 更新结束时才插入正文。
  await nextTick()
  if (!note || active.value !== note || !reader.value) return
  reader.value.scrollTop = positions.get(note.source) ?? 0
  strip.value?.querySelector('[aria-current=true]')?.scrollIntoView({ block: 'nearest', inline: 'nearest' })
}, { flush: 'post' })

function close(path: string) {
  const i = tabs.value.indexOf(path)
  tabs.value.splice(i, 1)
  positions.delete(path)
  if (selected.value === path) selected.value = tabs.value[i] ?? tabs.value[i - 1] ?? ''
  if (!selected.value) {
    list.value = true
    focus.value = false
  }
  save()
}
function filter(key: string, path = '') {
  if (key === 'recent' || key === 'favorites') sync()
  category.value = tag.value = ''
  scope.value = key
  fileFocus.value = false
  folder.value = path
  query.value = ''
  save()
  list.value = true
}
function open(note: Note) {
  if (!tabs.value.includes(note.source)) tabs.value.push(note.source)
  sync({ source: note.source })
  fileFocus.value = true
  selected.value = note.source
  save()
  if (matchMedia('(max-width: 700px)').matches) list.value = false
}
const controller = new AbortController()
let version = ''
let checking = false
let refreshTimer: number | undefined
let returnTimer: number | undefined
function refreshOnReturn() {
  clearTimeout(returnTimer)
  if (document.hidden || controller.signal.aborted) return
  // 聚焦和可见性事件可能连续触发，正在同步时保留最后一次刷新。
  returnTimer = window.setTimeout(() => {
    if (document.hidden || controller.signal.aborted) return
    if (checking || !canRefresh()) {
      refreshOnReturn()
      return
    }
    void load()
  }, 250)
}
let changes = 0
async function readVersion() {
  const response = await fetch('/api/library/version', { cache: 'no-store', signal: controller.signal })
  if (!response.ok) throw new Error()
  return response.text()
}
function canRefresh() {
  return !document.hidden && !controller.signal.aborted && !busy.value && !renaming.value &&
    !creating.value && !importing.value && !dragging.value && !document.querySelector('dialog[open]')
}
async function checkFiles() {
  if (checking || !canRefresh()) return
  checking = true
  const before = changes
  try {
    const latest = await readVersion()
    if (!canRefresh() || changes !== before) return
    if (version !== latest || failed.value) await load(latest)
  } catch {
    // 保留当前内容，等待下次轮询。
  } finally {
    checking = false
  }
}
async function load(latest?: string, discard?: DraftTab) {
  const generation = ++changes
  busy.value = true
  failed.value = false
  try {
    const snapshot = latest ?? await readVersion().catch(() => '')
    const response = await fetch(props.admin ? '/api/library' : '/api/library/mine', { cache: 'no-store', signal: controller.signal })
    if (!response.ok) throw new Error()
    const incoming: Note[] = await response.json()
    const hashes = crypto.subtle ? await Promise.all(incoming.map(n => identify(n.source))) : []
    const folderResponse = await fetch('/api/library/folders', { cache: 'no-store', signal: controller.signal })
    if (!folderResponse.ok) throw new Error()
    const folders: string[] = await folderResponse.json()
    const paths = [...buildTree(incoming, folders).keys()]
    const directoryHashes = crypto.subtle ? await Promise.all(paths.map(identify)) : []
    if (controller.signal.aborted || generation !== changes) return
    version = snapshot
    const updated = new Map(incoming.map(n => [n.source, n]))
    drafts.value = drafts.value.filter(draft => {
      if (draft === discard) {
        editors.get(draft.id)?.clearBackup()
        return false
      }
      const previous = bySource.value.get(draft.path)
      if (!previous) return true
      const current = updated.get(draft.path)
      const changed = !current || current.visibility !== previous.visibility ||
        current.modifiedAt !== previous.modifiedAt || current.title !== previous.title ||
        current.body !== previous.body
      if (changed && draft.dirty) draft.external = true
      return !changed || draft.dirty
    })
    directories.value = folders
    folderIds = new Map(directoryHashes)
    if (!initialized) unfolded.value.add('/')
    else {
      const available = new Set(paths)
      if (!available.has(folder.value)) folder.value = ''
      for (const path of unfolded.value) if (!available.has(path)) unfolded.value.delete(path)
    }
    ids = new Map(hashes)
    notes.value = incoming
    if (!initialized) {
      if (!restore() && incoming[0]) {
        selected.value = incoming[0].source
        tabs.value = [selected.value]
      } else if (!hasLayout && selected.value && matchMedia('(max-width: 700px)').matches) {
        list.value = false
      }
      initialized = true
      if (!matchMedia('(pointer: coarse), (hover: none)').matches) void findDrafts()
    } else {
      tabs.value = tabs.value.filter(path => draftFor(path) || bySource.value.has(path))
      if (!active.value && !draftFor(selected.value)) selected.value = tabs.value[0] ?? ''
      if (!selected.value) {
        list.value = true
        focus.value = false
      }
    }
    save()
    await sync()
  } catch {
    if (!initialized) failed.value = true
    version = ''
  } finally {
    busy.value = false
  }
}
type Existing = { title: string, body: string, revision: string, source: string, mediaId?: string, cover?: string }
type DraftTab = { recovered?: LocalDraft, external?: boolean, initial?: Existing, id: number, path: string, folder: string, title: string, dirty: boolean }
const drafts = ref<DraftTab[]>([])
const editors = shallowReactive(new Map<number, InstanceType<typeof DraftEditor>>())
const currentEditor = computed(() => editors.get(draftFor(selected.value)?.id ?? -1))
const gallery = ref<InstanceType<typeof ImageLibrary>>()
function openGallery() {
  gallery.value?.open()
}
async function galleryDrafts() {
  const local = await cache.pending(true)
  const documents = local.map(draft => ({ path: draft.source || draft.title || '未命名', body: draft.body, cover: draft.cover, active: false }))
  for (const draft of drafts.value) {
    const editor = editors.get(draft.id)
    if (editor && draft.dirty) documents.unshift({ path: draft.path, body: editor.body, cover: editor.cover, active: true })
  }
  return documents
}
function jumpImageReference(path: string) {
  const note = bySource.value.get(path)
  if (note) open(note)
  else if (draftFor(path)) selectTab(path)
}
provide('openImageLibrary', openGallery)
const backlinks = computed(() => indexBacklinks(notes.value))
const resolveNote = computed(() => noteResolver(notes.value))
function followReference(event: MouseEvent) {
  const target = (event.target as Element).closest<HTMLElement>('[data-note-target]')?.dataset.noteTarget
  if (!target) return
  const path = resolveNote.value(target)
  const note = path && bySource.value.get(path)
  if (note) return open(note)
  clearTimeout(noticeTimer)
  pathNotice.value = '未找到唯一匹配的笔记，请检查名称或使用完整相对路径。'
  noticeTimer = window.setTimeout(() => { pathNotice.value = '' }, 4000)
}
let nextDraft = 0
function draftFor(path: string) {
  return drafts.value.find(d => d.path === path)
}
const editError = ref('')
const opening = ref('')
const cacheWarning = ref(false)
const cache = createDraftCache(props.accountId, () => { cacheWarning.value = true })
const recoveries = ref<LocalDraft[]>([])
const recovery = computed(() => recoveries.value[0])
const recovering = ref(false)
const recoveryError = ref('')
const restoreOriginal = computed(() => recovery.value && bySource.value.get(recovery.value.source)?.visibility === 'PRIVATE'
  && !draftFor(recovery.value.source)?.dirty)
async function findDrafts() {
  try {
    const pending = await cache.pending()
    for (const draft of pending) {
      const note = bySource.value.get(draft.source)
      if (note && note.body === draft.body && note.title === (draft.title.trim() || '未命名')
          && (draft.cover === undefined || draft.cover === (note.cover ?? ''))) {
        void cache.update(draft.id)
      } else recoveries.value.push(draft)
    }
  } catch { cacheWarning.value = true }
}
function dismissRecovery() {
  if (!window.confirm('确定丢弃这份本机临时草稿？已保存的文件不受影响。')) return
  void cache.update(recovery.value.id)
  recoveries.value.shift()
  recoveryError.value = ''
}
async function recover() {
  if (recovering.value) return
  const draft = recovery.value
  recovering.value = true
  recoveryError.value = ''
  try {
    const note = bySource.value.get(draft.source)
    let initial: Existing | undefined
    if (note && restoreOriginal.value) {
      const response = await fetch('/api/library/edit', {
        method: 'POST', headers: { 'Content-Type': 'application/json', 'X-Blog-Request': '1' },
        body: JSON.stringify({ source: note.source }), signal: controller.signal,
      })
      if (!response.ok) throw new Error()
      initial = { ...await response.json(), source: note.source }
      if (draftFor(note.source)?.dirty) throw new Error()
      drafts.value = drafts.value.filter(item => item.path !== note.source)
    }
    const id = ++nextDraft
    const path = initial?.source ?? 'draft:' + id
    const folder = branches.value.has(draft.folder) ? draft.folder : '/'
    const external = !!initial && (draft.modifiedAt !== note?.modifiedAt ||
      initial.body !== note?.body || initial.title !== note?.title)
    drafts.value.push({ id, path, folder, initial, external, recovered: draft,
      title: draft.title.trim() || '未命名', dirty: true })
    if (!tabs.value.includes(path)) tabs.value.push(path)
    selected.value = path
    fileFocus.value = true
    recoveries.value.shift()
    save()
  } catch {
    recoveryError.value = '无法读取原文件，请刷新后重试。'
  } finally {
    recovering.value = false
  }
}
watch([selected, active], async ([path, note], _, cleanup) => {
  editError.value = opening.value = ''
  if (!note || note.visibility !== 'PRIVATE' || draftFor(path) || matchMedia('(pointer: coarse), (hover: none)').matches) return
  const request = new AbortController()
  cleanup(() => request.abort())
  opening.value = path
  try {
    const response = await fetch('/api/library/edit', {
      method: 'POST', headers: { 'Content-Type': 'application/json', 'X-Blog-Request': '1' },
      body: JSON.stringify({ source: path }), signal: request.signal,
    })
    if (!response.ok) throw new Error()
    const initial: Existing = { ...await response.json(), source: path }
    if (request.signal.aborted || draftFor(path)) return
    drafts.value.push({ id: ++nextDraft, path, folder: directory(note), title: initial.title, dirty: false, initial })
  } catch {
    if (!request.signal.aborted) editError.value = '无法打开编辑器，请刷新文件后重试。'
  } finally {
    if (!request.signal.aborted) opening.value = ''
  }
})
function startDraft(path: string) {
  newMenu.value = ''
  unfolded.value.add(path)
  const id = ++nextDraft
  const key = 'draft:' + id
  drafts.value.push({ id, path: key, folder: path, title: '未命名', dirty: false })
  tabs.value.push(key)
  fileFocus.value = true
  selected.value = key
  if (matchMedia('(max-width: 700px)').matches) list.value = false
}
function selectTab(path: string) {
  fileFocus.value = true
  const note = bySource.value.get(path)
  if (note) open(note)
  else selected.value = path
}
watch(selected, () => {
  strip.value?.querySelector('[aria-current=true]')?.scrollIntoView({ block: 'nearest', inline: 'nearest' })
}, { flush: 'post' })
async function savedDraft(draft: DraftTab, source: string, title: string, body: string, modifiedAt: number, cover: string) {
  changes++
  draft.external = false
  const previous = draft.path
  const now = new Date()
  const note: Note = { source, title, body, cover, visibility: 'PRIVATE', category: '未分类', tags: [],
    updated: now.toLocaleDateString('sv-SE'), modifiedAt, excerpt: body.slice(0, 120) }
  const index = notes.value.findIndex(item => item.source === source)
  if (index < 0) notes.value.unshift(note)
  else notes.value[index] = { ...notes.value[index], title, body, cover, modifiedAt }
  if (previous !== source) {
    movePanel(previous, source)
    draft.path = source
    tabs.value = tabs.value.map(path => path === previous ? source : path)
    if (selected.value === previous) selected.value = source
    sync({ source })
    if (crypto.subtle) ids.set(...await identify(source))
    save()
  }
}
async function closeTab(path: string) {
  const draft = draftFor(path)
  if (!draft) return close(path)
  await editors.get(draft.id)?.finish()
  if (drafts.value.includes(draft)) selected.value = draft.path
}
const discarding = ref<number>()
async function discardDraft(draft: DraftTab) {
  if (draft.path.startsWith('draft:')) {
    editors.get(draft.id)?.clearBackup()
    return removeDraft(draft)
  }
  if (busy.value || discarding.value !== undefined) return
  discarding.value = draft.id
  try {
    await load(undefined, draft)
  } finally {
    discarding.value = undefined
  }
}
function removeDraft(draft: DraftTab) {
  if (!drafts.value.includes(draft)) return
  drafts.value = drafts.value.filter(d => d.id !== draft.id)
  close(draft.path)
}
const renameDialog = ref<HTMLDialogElement>()
const renameField = ref<HTMLInputElement>()
const oldPath = ref('')
const newName = ref('')
const renameError = ref('')
const renaming = ref(false)
const fileMenu = ref<HTMLElement>()
const menuPath = ref('')
const facetDialog = ref<HTMLDialogElement>()
const manager = ref<InstanceType<typeof FacetManager>>()
async function facetsSaved(kind: 'category' | 'tag', from: string, to: string) {
  if (kind === 'tag') {
    if (tag.value === from) tag.value = to
  } else {
    const remap = (path: string) => {
      if (!includesCategory(path, from)) return path
      return to ? to + path.slice(from.length) : ''
    }
    category.value = !to && includesCategory(category.value, from) ? '未分类' : remap(category.value)
    expandedCategories.value = new Set([...expandedCategories.value].map(remap).filter(Boolean))
  }
  await load()
}
const facetNote = ref<Note>()
const facetCategory = ref('')
const facetTags = ref<string[]>([])
const tagInput = ref('')
const facetError = ref('')
const updatingFacets = ref(false)
const categoryChoices = computed(() => [...new Set(notes.value.map(n => categoryPath(n.category ?? '')))].sort())
const imageTab = ref(false)
const options = ref(imageOptions(props.accountId))
const imageError = ref('')
function saveOptions() {
  try {
    localStorage.setItem('image-upload.' + props.accountId, JSON.stringify(options.value))
    facetDialog.value?.close()
  } catch {
    imageError.value = '浏览器无法保存图片设置。'
  }
}
function editFacets(path: string) {
  const note = bySource.value.get(path)
  if (note && note.visibility !== 'PRIVATE') return
  options.value = imageOptions(props.accountId)
  imageError.value = ''
  imageTab.value = !note || !!draftFor(path)?.dirty
  facetNote.value = note
  facetCategory.value = !note || note.category === '未分类' ? '' : note.category
  facetTags.value = [...new Set(note?.tags)]
  tagInput.value = ''
  facetError.value = ''
  facetDialog.value?.showModal()
}
function addTag() {
  const name = tagInput.value.trim()
  if (name && !facetTags.value.includes(name)) facetTags.value.push(name)
  tagInput.value = ''
}
async function saveFacets() {
  const note = facetNote.value
  if (!note || updatingFacets.value || draftFor(note.source)?.dirty) return
  addTag()
  updatingFacets.value = true
  try {
    const result = await fetch('/api/library/facets', {
      method: 'POST', headers: { 'Content-Type': 'application/json', 'X-Blog-Request': '1' },
      body: JSON.stringify({ source: note.source, modifiedAt: note.modifiedAt, category: facetCategory.value, tags: facetTags.value }),
    })
    if (result.status !== 204) {
      facetError.value = result.status === 409 ? '文件已变化，请关闭窗口并刷新后重试。'
        : result.status === 422 ? '无法安全修改此文件的 YAML 标头，请检查格式。' : '保存失败，请检查文件和登录状态。'
      return
    }
    await load(undefined, draftFor(note.source))
    facetDialog.value?.close()
  } catch {
    facetError.value = '无法确认保存结果，请刷新检查。'
  } finally {
    updatingFacets.value = false
  }
}
const importInput = ref<HTMLInputElement>()
const directoryInput = ref<HTMLInputElement>()
const importStatus = ref('')
const importing = ref(false)
let importFolder = '/'
function chooseImports(path: string, directory = false) {
  fileMenu.value?.hidePopover()
  importFolder = path.endsWith('/') ? path : parentOf(path)
  const picker = directory ? directoryInput : importInput
  picker.value?.click()
}
async function importFiles(event: Event) {
  const input = event.target as HTMLInputElement
  if (!input?.files?.length || importing.value) return
  const batch = Array.from(input.files)
  const batchId = crypto.randomUUID?.()
  input.value = ''
  const folder = importFolder
  const directory = input === directoryInput.value
  const rootName = directory ? batch[0].webkitRelativePath.split('/')[0] : ''
  const destination = directory ? (folder === '/' ? '' : folder) + rootName + '/' : folder
  let skipped = 0
  importing.value = true
  const added: string[] = []
  const failures: string[] = []
  try {
    for (const [i, file] of batch.entries()) {
      if (controller.signal.aborted) return
      const path = directory ? file.webkitRelativePath : file.name
      const parts = path.split('/')
      if (directory && (parts.length < 2 || parts[0] !== rootName || parts.at(-1) !== file.name)) {
        failures.push(file.name + '（无法识别相对路径）')
        continue
      }
      if (!/\.md$/i.test(file.name) || parts.some(part => part.startsWith('.'))) {
        skipped++
        continue
      }
      importStatus.value = '正在导入 ' + (i + 1) + '/' + batch.length + ' · ' + path
      const subfolder = parts.slice(0, -1).join('/')
      try {
        const content = new TextDecoder('utf-8', { fatal: true }).decode(await file.arrayBuffer())
        const result = await fetch('/api/library/import', {
          method: 'POST', headers: { 'Content-Type': 'application/json', 'X-Blog-Request': '1' },
          body: JSON.stringify({ folder, subfolder, name: file.name, content, batchId }), signal: controller.signal,
        })
        if (result.status === 201) added.push(await result.text())
        else failures.push(path + (result.status === 422 ? '（正文或文件头格式有误）'
          : result.status === 409 ? '（目标路径冲突）' : result.status === 400 ? '（文件名或目录无效）' : '（请求失败）'))
      } catch (error) {
        failures.push(path + (error instanceof TypeError && error.message.includes('encoding')
          ? '（请使用 UTF-8）' : '（读取或上传失败，请检查目录）'))
      }
    }
    if (added.length) {
      await load()
      clearSelection()
      for (let path = destination; path !== '/'; path = parentOf(path)) unfolded.value.add(path)
      unfolded.value.add('/')
      filter('', destination)
    }
    importStatus.value = (added.length === 1 ? '已导入 ' + added[0] : '已导入 ' + added.length + ' 篇笔记') +
      (skipped ? '，跳过 ' + skipped + ' 个非 Markdown 或隐藏文件' : '') +
      (failures.length ? '，失败 ' + failures.length + ' 项：' + failures.join('、') : '')
  } finally {
    importing.value = false
  }
}
const clipboard = ref<{ paths: string[], copy: boolean }>()
const picked = ref(new Set<string>())
const hasSelectedNotes = computed(() => [...picked.value].some(path => bySource.value.get(path)?.visibility === 'PRIVATE'))
async function batchFacetsSaved() {
  clearSelection()
  await load()
}
const inList = ref(false)
let anchor = ''
const visiblePaths = computed(() => inList.value
  ? results.value.map(n => n.source)
  : rows.value.map(r => r.file?.source ?? r.node.path).filter(path => path !== '/'))
watch([nav, list, focus], clearSelection)
watch(visiblePaths, paths => {
  const visible = new Set(paths)
  for (const path of picked.value) if (!visible.has(path)) picked.value.delete(path)
  if (!visible.has(anchor)) anchor = ''
})
function clearSelection() {
  picked.value.clear()
  anchor = ''
}
function choose(event: MouseEvent, path: string, listPane = false) {
  if (inList.value !== listPane) clearSelection()
  inList.value = listPane
  const add = event.ctrlKey || event.metaKey
  if (path === '/' || (!add && !event.shiftKey)) {
    clearSelection()
    if (path !== '/') anchor = path
    const note = bySource.value.get(path)
    if (note) open(note)
    else filter('', path)
    return
  }
  const paths = visiblePaths.value
  const start = paths.indexOf(anchor)
  if (event.shiftKey && start >= 0) {
    if (!add) picked.value.clear()
    const end = paths.indexOf(path)
    for (const item of paths.slice(Math.min(start, end), Math.max(start, end) + 1)) picked.value.add(item)
  } else {
    anchor = path
    if (picked.value.has(path)) picked.value.delete(path)
    else picked.value.add(path)
  }
}
function sources(path: string) {
  if (!picked.value.has(path)) return [path]
  return [...picked.value].filter(item => {
    for (let dir = parentOf(item); dir !== '/'; dir = parentOf(dir)) {
      if (picked.value.has(dir)) return false
    }
    return true
  })
}
const dragging = ref('')
const hoverFolder = ref('')
let expandTimer: number | undefined
function parentOf(path: string) {
  const leaf = path.replace(/\/$/, '')
  return leaf.slice(0, leaf.lastIndexOf('/') + 1) || '/'
}
function canDrag(path: string) {
  return path !== '/' && !busy.value && !renaming.value &&
    !matchMedia('(pointer: coarse), (hover: none)').matches &&
    (path.endsWith('/') || bySource.value.get(path)?.visibility === 'PRIVATE')
}
function startDrag(event: DragEvent, path: string) {
  if (!event.dataTransfer || !sources(path).every(canDrag)) {
    event.preventDefault()
    return
  }
  dragging.value = path
  event.dataTransfer.effectAllowed = 'move'
  event.dataTransfer.setData('application/x-library-item', 'internal')
  closeNewMenu()
}
function clearHover() {
  clearTimeout(expandTimer)
  hoverFolder.value = ''
}
function endDrag() {
  clearHover()
  dragging.value = ''
}
function allowedTarget(path: string) {
  return !!dragging.value && sources(dragging.value).every(source =>
    !(source.endsWith('/') && path.startsWith(source)) && path !== parentOf(source))
}
function overFolder(event: DragEvent, path: string) {
  if (!dragging.value || !event.dataTransfer) return
  event.preventDefault()
  const allowed = allowedTarget(path)
  event.dataTransfer.dropEffect = allowed ? 'move' : 'none'
  if (path === hoverFolder.value) return
  clearHover()
  hoverFolder.value = path
  if (!unfolded.value.has(path) && (allowed || path === parentOf(dragging.value))) {
    expandTimer = window.setTimeout(() => unfolded.value.add(path), 600)
  }
}
function leaveFolder(event: DragEvent) {
  if (!(event.currentTarget as HTMLElement).contains(event.relatedTarget as Node | null)) clearHover()
}
function dropFolder(event: DragEvent, path: string) {
  if (!dragging.value) return
  event.preventDefault()
  if (allowedTarget(path)) transfer(sources(dragging.value), false, path)
  endDrag()
}
const destination = ref('/')
const action = ref<'rename' | 'move' | 'copy'>('rename')
function context(event: MouseEvent, path: string) {
  if (renaming.value || busy.value || matchMedia('(pointer: coarse), (hover: none)').matches) return
  event.preventDefault()
  const menu = fileMenu.value!
  menuPath.value = path
  menu.showPopover()
  nextTick(() => {
    menu.style.left = Math.max(4, Math.min(event.clientX, innerWidth - menu.offsetWidth - 6)) + 'px'
    menu.style.top = Math.max(4, Math.min(event.clientY, innerHeight - menu.offsetHeight - 6)) + 'px'
  })
}
const pathNotice = ref('')
let noticeTimer: number | undefined
const localExplorer = ref(false)
const revealing = ref(false)
async function checkExplorer() {
  if (!props.admin || !['localhost', '127.0.0.1'].includes(location.hostname)) return
  try {
    const response = await fetch('/api/library/explorer', { cache: 'no-store', signal: controller.signal })
    localExplorer.value = response.ok && await response.json() === true
  } catch {
    localExplorer.value = false
  }
}
async function reveal(source: string) {
  fileMenu.value?.hidePopover()
  if (!localExplorer.value || revealing.value) return
  revealing.value = true
  try {
    const response = await fetch('/api/library/explorer', {
      method: 'POST', headers: { 'Content-Type': 'application/json', 'X-Blog-Request': '1' },
      body: JSON.stringify({ source }), signal: controller.signal,
    })
    if (response.status !== 204) throw new Error()
  } catch {
    clearTimeout(noticeTimer)
    pathNotice.value = '无法打开本机目录，请检查文件是否仍在原位置。'
    noticeTimer = window.setTimeout(() => { pathNotice.value = '' }, 4000)
  } finally {
    revealing.value = false
  }
}
const exporting = ref(false)
const exportDialog = ref<HTMLDialogElement>()
const exportPaths = ref<string[]>([])
const exportSelection = ref(new Set<string>())
const downloadable = computed(() => exportPaths.value.filter(path => !draftFor(path)?.dirty))
function previewExport(path: string) {
  fileMenu.value?.hidePopover()
  if (exporting.value) return
  exportPaths.value = picked.value.has(path)
    ? visiblePaths.value.filter(item => picked.value.has(item) && !item.endsWith('/'))
    : [path]
  exportSelection.value = new Set(downloadable.value)
  exportDialog.value?.showModal()
}
async function exportMarkdown() {
  const files = exportPaths.value.filter(path => exportSelection.value.has(path))
  if (exporting.value || !files.length) return
  exportDialog.value?.close()
  clearTimeout(noticeTimer)
  if (files.some(p => draftFor(p)?.dirty)) {
    pathNotice.value = '所选笔记有未保存的修改，请先保存再导出。'
  } else {
    exporting.value = true
    let sent = 0
    try {
      for (const source of files) {
        pathNotice.value = '正在导出 ' + (sent + 1) + '/' + files.length
        const response = await fetch('/api/library/export', {
          method: 'POST', headers: { 'Content-Type': 'application/json', 'X-Blog-Request': '1' },
          body: JSON.stringify({ source }), signal: controller.signal,
        })
        if (!response.ok || !response.headers.get('content-type')?.startsWith('application/octet-stream')) throw new Error()
        const link = document.createElement('a')
        const url = URL.createObjectURL(await response.blob())
        link.href = url
        link.download = source.split('/').pop()!
        link.click()
        window.setTimeout(() => URL.revokeObjectURL(url), 30000)
        sent++
      }
      pathNotice.value = sent === 1 ? '已发起下载' : '已发起 ' + sent + ' 个下载，请允许浏览器下载多个文件。'
    } catch {
      pathNotice.value = '导出在「' + files[sent] + '」处停止，已发起 ' + sent + ' 个下载。'
    } finally {
      exporting.value = false
    }
  }
  noticeTimer = window.setTimeout(() => { pathNotice.value = '' }, 5000)
}
async function copyRelativePaths(path: string) {
  fileMenu.value?.hidePopover()
  const paths = picked.value.has(path)
    ? visiblePaths.value.filter(item => picked.value.has(item))
    : [path]
  try {
    await navigator.clipboard.writeText(paths.join('\n'))
    pathNotice.value = paths.length === 1 ? '已复制相对路径' : '已复制 ' + paths.length + ' 条相对路径'
  } catch {
    pathNotice.value = '复制失败，请检查浏览器剪贴板权限'
  }
  clearTimeout(noticeTimer)
  noticeTimer = window.setTimeout(() => { pathNotice.value = '' }, 3000)
}
function capture(path: string, copy: boolean) {
  fileMenu.value?.hidePopover()
  if (path !== '/') clipboard.value = { paths: sources(path), copy }
}
function transfer(paths: string[], copy: boolean, target: string) {
  fileMenu.value?.hidePopover()
  if (renaming.value) return
  action.value = copy ? 'copy' : 'move'
  destination.value = target
  renameError.value = ''
  void rename(paths)
}
function paste(path: string) {
  if (!clipboard.value) return
  const parent = path.endsWith('/') ? path : path.slice(0, path.lastIndexOf('/') + 1) || '/'
  transfer(clipboard.value.paths, clipboard.value.copy, parent)
}
const bin = ref<InstanceType<typeof LibraryTrash>>()
const trashDialog = ref<HTMLDialogElement>()
const trashPaths = ref<string[]>([])
const trashFiles = ref<string[]>([])
const trashError = ref('')
function affected(path: string) {
  return trashPaths.value.some(p => path === p || (p.endsWith('/') && path.startsWith(p)))
}
function trashBlocker() {
  if (trashFiles.value.some(p => bySource.value.get(p)?.visibility !== 'PRIVATE'))
    return '包含已公开文章，暂不能移入回收站。'
  if (saving.value || drafts.value.some(d => (affected(d.path) || affected(d.folder)) && (d.dirty || !bySource.value.has(d.path))))
    return '请先保存修改或关闭空白笔记。'
  return ''
}
function askTrash(path: string) {
  fileMenu.value?.hidePopover()
  if (path === '/' || busy.value || renaming.value || matchMedia('(pointer: coarse), (hover: none)').matches) return
  trashPaths.value = sources(path)
  trashFiles.value = notes.value.map(n => n.source).filter(affected)
  trashError.value = trashBlocker()
  trashDialog.value?.showModal()
}
async function moveToTrash() {
  if (renaming.value || trashError.value) return
  trashError.value = trashBlocker()
  if (trashError.value) return
  renaming.value = true
  try {
    await queue
    const response = await fetch('/api/library/trash', {
      method: 'POST', headers: { 'Content-Type': 'application/json', 'X-Blog-Request': '1' },
      body: JSON.stringify({ paths: trashPaths.value, files: trashFiles.value }),
    })
    if (response.status !== 204) {
      trashError.value = response.status === 403 ? '包含公开文章或没有删除权限。'
        : response.status === 422 ? '目录中包含非 Markdown 文件，请先移出这些文件。'
        : response.status === 400 ? '路径无效或目录中含有隐藏项、链接。'
        : '无法确认删除结果，请刷新文件后检查。'
      return
    }
    clearSelection()
    drafts.value = drafts.value.filter(d => !affected(d.path))
    for (const path of [...tabs.value]) if (affected(path)) close(path)
    if (clipboard.value?.paths.some(affected)) clipboard.value = undefined
    trashDialog.value?.close()
    await load()
  } catch {
    trashError.value = '无法确认删除结果，请刷新文件后检查。'
  } finally {
    renaming.value = false
  }
}
function fileKey(event: KeyboardEvent, path: string) {
  if (renaming.value) return
  if (event.key === 'Escape') return clearSelection()
  if (event.key === 'Delete' && !event.repeat) {
    event.preventDefault()
    return askTrash(path)
  }
  if (event.key === 'F2' && picked.value.size > 1 && picked.value.has(path)) return
  if (event.key === 'F2') return beginRename(event, path)
  if (!(event.ctrlKey || event.metaKey) || event.altKey || event.shiftKey) return
  const key = event.key.toLowerCase()
  if (!['c','x','v'].includes(key)) return
  event.preventDefault()
  if (key === 'v') paste(path)
  else capture(picked.value.values().next().value ?? path, key === 'c')
}
function beginRename(event: Event, path: string) {
  fileMenu.value?.hidePopover()
  action.value = 'rename'
  if (path === '/' || busy.value || matchMedia('(pointer: coarse), (hover: none)').matches) return
  event.preventDefault()
  oldPath.value = path
  newName.value = path.replace(/\/$/, '').split('/').pop()!
  if (!path.endsWith('/')) newName.value = newName.value.slice(0, -3)
  renameError.value = ''
  renameDialog.value?.showModal()
  nextTick(() => renameField.value?.select())
}
async function rename(paths = [oldPath.value]) {
  const moving = action.value !== 'rename'
  if (renaming.value || (!moving && !newName.value.trim())) return
  if (moving && paths.some(path => path.endsWith('/') && destination.value.startsWith(path))) {
    renameError.value = '不能放入自身或子目录，请另选目录。'
    return
  }
  if (drafts.value.some(d => d.dirty || !bySource.value.has(d.path))) {
    renameError.value = '请先保存修改或关闭空白笔记。'
    return
  }
  renaming.value = true
  let completed = 0
  try {
    await queue
    for (const source of paths) {
      const response = await fetch(moving ? '/api/library/transfer' : '/api/library/rename', {
        method: 'POST', headers: { 'Content-Type': 'application/json', 'X-Blog-Request': '1' },
        body: JSON.stringify(moving ? { source, destination: destination.value, copy: action.value === 'copy' } : { source, name: newName.value.trim() }),
      })
      if (!response.ok) {
        renameError.value = response.status === 409 ? '名称已存在或文件有变化，请检查后重试。'
          : response.status === 403 ? '此次操作涉及公开文章，暂不支持。'
          : response.status === 422 ? '目录包含非 Markdown 文件，无法完整复制。'
          : response.status === 400 ? '名称或目标目录无效。' : '操作失败，请刷新后重试。'
        return
      }
      const target = await response.text()
      completed++
      if (action.value === 'copy') continue
      function remap(path: string) {
        return path === source || (source.endsWith('/') && path.startsWith(source))
          ? target + path.slice(source.length) : path
      }
      const clip = clipboard.value
      if (clip) {
        clip.paths = clip.paths.filter(p => clip.copy || remap(p) === p).map(remap)
        if (!clip.paths.length) clipboard.value = undefined
      }
      drafts.value = []
      tabs.value = tabs.value.map(remap)
      for (const path of new Set([...panels.keys(), ...yamlViews])) movePanel(path, remap(path))
      selected.value = remap(selected.value)
      folder.value = remap(folder.value)
      unfolded.value = new Set([...unfolded.value].map(remap))
      for (const [path, y] of [...positions]) {
        positions.delete(path)
        positions.set(remap(path), y)
      }
    }
    renameDialog.value?.close()
  } catch {
    renameError.value = '无法确认结果，请刷新查看。'
  } finally {
    if (renameError.value && paths.length > 1) {
      renameError.value = '已完成 ' + completed + '/' + paths.length + '，在「' + paths[completed] + '」处停止。' + renameError.value
    }
    if (completed) {
      clearSelection()
      if (moving) unfolded.value.add(destination.value)
      await load()
      if (moving && !renameError.value) filter('', destination.value)
    }
    renaming.value = false
  }
}
const profile = ref<HTMLElement>()
const quick = ref<InstanceType<typeof QuickPanel>>()
const quickTrigger = ref<HTMLButtonElement>()
function showPanel(value: Panel) {
  focus.value = false
  outline.value = true
  panel.value = value
}
const commands = computed(() => {
  const items = [
    { title: focus.value ? '退出专注阅读' : '专注阅读', run: () => { focus.value = !focus.value } },
    { title: '显示导航', run: () => { focus.value = false; nav.value = true } },
    { title: '显示文章列表', run: () => { focus.value = false; list.value = true } },
  ]
  if (selected.value) items.push(
    { title: '文章大纲', run: () => showPanel('outline') },
    { title: '笔记属性', run: () => showPanel('properties') },
    { title: '反向引用', run: () => showPanel('links') },
  )
  const path = selected.value
  if (active.value && !saving.value) items.push({
    title: favorites.value.has(path) ? '取消收藏' : '收藏笔记',
    run: () => { void toggleFavorite(path) },
  })
  if (!busy.value && !failed.value && !renaming.value && !matchMedia('(pointer: coarse), (hover: none)').matches) {
    const target = folder.value || (active.value ? parentOf(path) : '/')
    items.unshift({ title: '新建笔记 · ' + target, run: () => startDraft(target) })
  }
  if (!busy.value) items.push({ title: '刷新文件', run: () => { void load() } })
  return items
})
const trigger = ref<HTMLButtonElement>()
const expanded = ref(false)
function outside(event: Event) {
  if (!(event.target as Element).closest('.add-note, .new-options')) newMenu.value = ''
  if (!profile.value?.contains(event.target as Node)) expanded.value = false
}
onMounted(() => {
  void checkExplorer()
  window.addEventListener('resize', closeNewMenu)
  window.addEventListener('pagehide', save)
  document.addEventListener('pointerdown', outside)
  document.addEventListener('focusin', outside)
  load()
  refreshTimer = window.setInterval(checkFiles, 8000)
  window.addEventListener('focus', refreshOnReturn)
  document.addEventListener('visibilitychange', refreshOnReturn)
})
onUnmounted(() => {
  clearInterval(refreshTimer)
  clearTimeout(returnTimer)
  window.removeEventListener('focus', refreshOnReturn)
  document.removeEventListener('visibilitychange', refreshOnReturn)
  clearTimeout(noticeTimer)
  window.removeEventListener('resize', closeNewMenu)
  save()
  window.removeEventListener('pagehide', save)
  endDrag()
  controller.abort()
  document.removeEventListener('pointerdown', outside)
  document.removeEventListener('focusin', outside)
})
</script>

<template>
  <div class="library">
    <QuickPanel ref="quick" :notes="notes" :recent="recent" :commands="commands" @open="selectTab" @execute="quickTrigger?.blur()" />
    <header>
      <button title="导航" :aria-pressed="nav && !focus" @click="nav = focus || !nav; focus = false"><PanelLeft /></button>
      <button title="文章列表" :aria-pressed="list && !focus" @click="list = focus || !list; focus = false"><List /></button>
      <strong>{{ admin ? '知识库' : '创作中心' }}</strong>
      <button ref="quickTrigger" title="快捷面板 (Ctrl+K)" aria-label="快捷面板" @click="quick?.show()"><Search /></button>
      <button title="刷新文件" :disabled="busy" @click="load()"><RefreshCw /></button>
      <button v-if="!focus" title="大纲、属性与反向引用" aria-label="大纲、属性与反向引用" :aria-pressed="outline" @click="outline = !outline"><PanelRight /></button>
      <button title="专注阅读" :aria-pressed="focus" @click="focus = !focus"><Minimize2 v-if="focus" /><Maximize2 v-else /></button>
      <div v-if="picked.size" class="clip selection">
        <span>已选 {{ picked.size }} 项</span>
        <button v-if="hasSelectedNotes" class="batch-facets" :disabled="busy" @click="manager?.openBatch(picked)">分类与标签</button>
        <button aria-label="取消选择" @click="clearSelection"><X /></button>
      </div>
      <div ref="profile" class="profile" @keydown.esc="expanded = false; trigger?.focus()">
        <button ref="trigger" :aria-label="name + '的个人菜单'" :aria-expanded="expanded" @click="expanded = !expanded">
          <img v-if="admin && owner.avatar" :src="owner.avatar" alt="" /><CircleUserRound v-else />
          <span class="user">{{ name }}</span>
        </button>
        <div v-if="expanded" class="personal">
          <b>{{ name }}</b>
          <small>{{ admin ? '站长' : review ? '投稿作者 · 发布需审核' : '投稿作者 · 可直接发布' }}</small>
          <a href="/"><ArrowLeft />返回博客</a>

          <button class="desktop" disabled><Settings />{{ admin ? '站点设置' : '个人设置' }}<small>未开放</small></button>
          <button :disabled="pending || drafts.some(d => d.dirty)" @click="$emit('logout')"><LogOut />退出登录</button>
          <p v-if="error" role="alert">{{ error }}</p>
        </div>
      </div>
    </header>
    <div v-if="pathNotice" role="status" class="path-notice">{{ pathNotice }}</div>
    <input ref="importInput" type="file" accept=".md" multiple hidden @change="importFiles" />
    <input ref="directoryInput" type="file" webkitdirectory multiple hidden @change="importFiles" />
    <div v-if="importStatus" class="import-status" role="status">
      <span>{{ importStatus }}</span>
      <button v-if="!importing" aria-label="关闭导入提示" @click="importStatus = ''"><X /></button>
    </div>
    <div ref="fileMenu" popover="auto" class="file-menu">
      <template v-if="menuPath !== '/'">
        <button @click="capture(menuPath, true)">复制 <small>Ctrl+C</small></button>
        <button @click="capture(menuPath, false)">剪切 <small>Ctrl+X</small></button>
      </template>
      <button :disabled="!clipboard" @click="paste(menuPath)">粘贴 <small>Ctrl+V</small></button>
      <template v-if="menuPath !== '/' && (!picked.has(menuPath) || picked.size === 1)">
        <button @click="beginRename($event, menuPath)">重命名 <small>F2</small></button>
      </template>
      <button v-if="localExplorer" :disabled="revealing" @click="reveal(menuPath)">
        {{ menuPath.endsWith('/') ? '在资源管理器中打开' : '打开所在目录' }}
      </button>
      <button v-if="menuPath !== '/'" @click="copyRelativePaths(menuPath)">复制相对路径</button>
      <button :disabled="importing" @click="chooseImports(menuPath)">导入文件</button>
      <button :disabled="importing" @click="chooseImports(menuPath, true)">导入文件夹</button>
      <button v-if="!menuPath.endsWith('/')" :disabled="exporting" @click="previewExport(menuPath)">导出 Markdown</button>
      <button v-if="menuPath !== '/'" class="danger" @click="askTrash(menuPath)">移入回收站 <small>Delete</small></button>
    </div>
    <dialog ref="exportDialog" class="export-list" aria-labelledby="export-title">
      <div>
        <h2 id="export-title">导出 Markdown</h2>
        <button aria-label="关闭导出预览" @click="exportDialog?.close()"><X /></button>
      </div>
      <div>
        <label>
          <input type="checkbox" :disabled="!downloadable.length"
            :checked="!!downloadable.length && exportSelection.size === downloadable.length"
            :indeterminate="exportSelection.size > 0 && exportSelection.size < downloadable.length"
            @change="exportSelection = new Set(exportSelection.size === downloadable.length ? [] : downloadable)" />
          全选
        </label>
        <small>已选 {{ exportSelection.size }} / {{ exportPaths.length }} 篇</small>
      </div>
      <ul>
        <li v-for="path in exportPaths" :key="path">
          <label>
            <input v-model="exportSelection" type="checkbox" :value="path" :disabled="draftFor(path)?.dirty" />
            <FileText />
            <span><b>{{ path.split('/').pop() }}</b><small>{{ path }}</small></span>
            <small v-if="draftFor(path)?.dirty">请先保存</small>
          </label>
        </li>
      </ul>
      <footer>
        <button @click="exportDialog?.close()">取消</button>
        <button class="download" :disabled="!exportSelection.size" @click="exportMarkdown">下载所选（{{ exportSelection.size }}）</button>
      </footer>
    </dialog>
    <LibraryTrash ref="bin" :reload="load" />
    <ImageLibrary ref="gallery" :owner="accountId" :can-insert="!!currentEditor && !currentEditor.reading"
      :drafts="galleryDrafts" @jump="jumpImageReference"
      @insert="currentEditor?.textField?.insertGalleryImage($event)" />
    <dialog ref="trashDialog" aria-labelledby="trash-title" @cancel="renaming && $event.preventDefault()">
      <form @submit.prevent="moveToTrash">
        <strong id="trash-title">移入回收站？</strong>
        <p>已选 {{ trashPaths.length }} 项，共涉及 {{ trashFiles.length }} 篇笔记。</p>
        <ul class="trash-paths"><li v-for="path in trashPaths" :key="path">{{ path }}</li></ul>
        <p v-if="trashError" role="alert">{{ trashError }}</p>
        <p v-else>原件将保留在回收站中，收藏和最近打开记录将清除。</p>
        <div>
          <button type="button" autofocus :disabled="renaming" @click="trashDialog?.close()">取消</button>
          <button type="submit" class="danger" :disabled="renaming || !!trashError">{{ renaming ? '正在移动…' : '移入回收站' }}</button>
        </div>
      </form>
    </dialog>
    <FacetManager ref="manager" :notes="notes" :dirty="drafts.filter(d => d.dirty).map(d => d.path)"
      @saved="facetsSaved" @batch-saved="batchFacetsSaved" />
    <dialog ref="facetDialog" aria-label="设置" @cancel="updatingFacets && $event.preventDefault()">
      <div class="settings-tabs">
        <button :aria-pressed="!imageTab" :disabled="!facetNote || updatingFacets || draftFor(facetNote.source)?.dirty"
          title="保存笔记后可设置分类与标签" @click="imageTab = false">分类与标签</button>
        <button :aria-pressed="imageTab" :disabled="updatingFacets" @click="imageTab = true">图片上传</button>
      </div>
      <form v-if="imageTab" class="image-options" @submit.prevent="saveOptions">
        <label>上传方式
          <select v-model="options.mode">
            <option value="original">直接上传原图</option>
            <option value="compress">同格式压缩</option>
            <option value="webp">转换为 WebP</option>
          </select>
        </label>
        <template v-if="options.mode !== 'original'">
          <label>质量 {{ options.quality }}%
            <input v-model.number="options.quality" type="range" min="40" max="100" aria-label="图片质量" />
          </label>
          <label><input v-model="options.keep" type="checkbox" /> 同时保留原图</label>
          <small>处理后长边最多 2560 像素。GIF 和动画图片保留原文件。质量仅影响 JPEG 和 WebP。同格式压缩未变小时使用原图。</small>
        </template>
        <small>仅影响本浏览器当前账号之后选择、粘贴和拖入的图片。</small>
        <p v-if="imageError" role="alert">{{ imageError }}</p>
        <div>
          <button type="button" @click="facetDialog?.close()">取消</button>
          <button class="confirm">保存</button>
        </div>
      </form>
      <form v-else class="facet-form" @submit.prevent="saveFacets">
        <small>{{ facetNote?.source }}</small>
        <label>分类<input v-model="facetCategory" list="category-options" placeholder="用 / 分层，留空为未分类" /></label>
        <datalist id="category-options"><option v-for="name in categoryChoices" :key="name" :value="name" /></datalist>
        <label>标签<input v-model="tagInput" list="tag-options" placeholder="选择或输入标签，回车添加"
          @keydown.enter.prevent="!$event.isComposing && addTag()" /></label>
        <datalist id="tag-options"><option v-for="[name] in tagCounts" :key="name" :value="name" /></datalist>
        <div v-if="facetTags.length" class="chosen-tags">
          <button v-for="(name, i) in facetTags" :key="name" type="button" :aria-label="'移除标签 ' + name"
            @click="facetTags.splice(i, 1)">{{ name }}<X /></button>
        </div>
        <p v-if="facetNote && draftFor(facetNote.source)?.dirty" role="alert">请先保存笔记正文。</p>
        <p v-else-if="facetError" role="alert">{{ facetError }}</p>
        <div>
          <button type="button" :disabled="updatingFacets" @click="facetDialog?.close()">取消</button>
          <button class="confirm" :disabled="updatingFacets || draftFor(facetNote?.source ?? '')?.dirty">保存</button>
        </div>
      </form>
    </dialog>
    <dialog ref="renameDialog" aria-labelledby="rename-title" @cancel="renaming && $event.preventDefault()">
      <form @submit.prevent="rename()">
        <b id="rename-title">{{ oldPath.endsWith('/') ? '重命名文件夹' : '重命名文件' }}</b>
        <small>{{ oldPath }}</small>
        <input ref="renameField" v-model="newName" required maxlength="160" aria-label="新名称" :readonly="renaming" />
        <small v-if="!oldPath.endsWith('/')">保留 .md 扩展名，笔记标题不变。</small>
        <p v-if="renameError" role="alert">{{ renameError }}</p>
        <div>
          <button type="button" :disabled="renaming" @click="renameDialog?.close()">取消</button>
          <button class="confirm" :disabled="renaming || !newName.trim()">重命名</button>
        </div>
      </form>
    </dialog>
    <p v-if="syncError" role="alert">收藏或阅读记录同步失败，请刷新后重试。</p>
    <p v-if="action !== 'rename' && renameError" role="alert" class="transfer-error">
      {{ renameError }} <button aria-label="关闭提示" @click="renameError = ''"><X /></button>
    </p>
    <div class="panes" :inert="renaming">
      <nav v-if="nav && !focus" @scroll="closeNewMenu">
        <button v-for="f in filters" :key="f.key" :aria-pressed="!highlightFile && !folder && !category && !tag && scope === f.key" @click="filter(f.key)">
          <component :is="f.icon" />{{ f.name }}<small>{{ collection(f.key).length }}</small>
        </button>
        <button class="open-bin" :disabled="busy" @click="openGallery"><Images />图片管理</button>
        <button class="open-bin" :disabled="busy" @click="bin?.open()"><Trash2 />回收站</button>
        <details class="facets">
          <summary title="右键分类名称进行管理">分类</summary>
          <div v-for="{ node, depth } in categoryRows" :key="node.path" class="entry"
            :style="{ paddingLeft: Math.min(depth, 6) * 12 + 'px' }">
            <button v-if="node.children.size" class="toggle" :aria-expanded="expandedCategories.has(node.path)"
              :aria-label="'展开或收起' + node.name" @click="toggleCategory(node.path)"><ChevronRight /></button>
            <i v-else />
            <button :title="node.path" :aria-pressed="!highlightFile && category === node.path" @click="selectFacet('category', node.path)"
              @contextmenu="manager?.open($event, 'category', node.path)">
              <span>{{ node.name }}</span><small>{{ node.count }}</small>
            </button>
          </div>
          <p v-if="!categoryRows.length">暂无分类</p>
        </details>
        <details class="facets">
          <summary title="右键标签名称进行管理">标签</summary>
          <div class="tags">
            <button v-for="[name, count] in tagCounts" :key="name" :aria-pressed="!highlightFile && tag === name"
              @contextmenu="manager?.open($event, 'tag', name)" @click="selectFacet('tag', name)">{{ name }} <small>{{ count }}</small></button>
          </div>
          <p v-if="!tagCounts.length">暂无标签</p>
        </details>
        <div class="tree-heading" title="右键或 F2 重命名文件和文件夹">
          <h2>文件目录</h2>
          <button @click="showFiles = !showFiles; save()">
            {{ showFiles ? '隐藏笔记' : '显示笔记' }}
          </button>
        </div>
        <div v-if="clipboard" class="clip">
          <span :title="clipboard.paths.join('\n')" >{{ clipboard.copy ? '已复制' : '待移动' }} · {{ clipboard.paths.length === 1 ? clipboard.paths[0] : clipboard.paths.length + ' 项' }}</span>
          <button aria-label="清空剪贴板" @click="clipboard = undefined"><X /></button>
        </div>
        <div v-for="{ node, depth, file } in rows" :key="file?.source ?? node.path"
          class="entry" :style="{ paddingLeft: Math.min(depth, 6) * 12 + 'px' }"
          :class="{ 'drop-target': !file && hoverFolder === node.path && allowedTarget(node.path) }"
          @dragover="!file && overFolder($event, node.path)" @dragleave="!file && leaveFolder($event)"
          @drop="!file && dropFolder($event, node.path)">
          <template v-if="file">
            <i aria-hidden="true" />
            <button :draggable="canDrag(file.source)" @dragstart="startDrag($event, file.source)" @dragend="endDrag"
              :title="file.source" @contextmenu="context($event, file.source)" @keydown="fileKey($event, file.source)" :aria-current="!picked.size && highlightFile && selected === file.source" :class="{ picked: picked.has(file.source) }" @click="choose($event, file.source)">
              <FileText /><span>{{ file.source.split('/').pop() }}</span>
            </button>
          </template>
          <template v-else>
            <button v-if="node.children.size || (showFiles && node.files.length)" class="toggle"
              :aria-label="node.name" :aria-expanded="unfolded.has(node.path)" @click="toggle(node.path)">
              <ChevronRight />
            </button>
            <i v-else />
            <button :draggable="canDrag(node.path)" @dragstart="startDrag($event, node.path)" @dragend="endDrag"
              class="folder-name" :title="node.path" @contextmenu="context($event, node.path)" @keydown="fileKey($event, node.path)" :aria-pressed="!picked.size && !highlightFile && folder === node.path"
              :class="{ picked: picked.has(node.path) }" @click="choose($event, node.path)" @dblclick.exact="toggle(node.path)">
              <Folder /><span>{{ node.name }}</span>
            </button>
            <button class="add-note" :title="'在' + node.name + '中新建'" :disabled="creating"
              :aria-expanded="newMenu === node.path" :aria-label="'在' + node.name + '中新建'"
              @click="toggleNewMenu(node.path, $event)" @keydown.esc="dismissNewMenu">+</button>
            <div v-if="newMenu === node.path" class="new-options" :style="menuPosition" @keydown.esc="dismissNewMenu">
              <button @click="startDraft(node.path)"><PenLine />新建笔记</button>
              <button @click="newMenu = ''; beginFolder(node.path)"><FolderPlus />新建文件夹</button>
            </div>
            <div v-if="creatingIn === node.path" class="new-folder">
              <input v-model="folderName" :readonly="creating" aria-label="新文件夹名称" placeholder="文件夹名称"
                maxlength="120" @keydown.enter.prevent="!$event.isComposing && createFolder()"
                @keydown.esc="!creating && (creatingIn = '')" />
              <small v-if="folderError" role="alert">{{ folderError }}</small>
              <small v-else>Enter 创建 · Esc 取消</small>
            </div>
          </template>
        </div>
      </nav>
      <section v-if="list && !focus" :class="{ compact: view === 'title' }">
        <div class="list-tools">
          <input v-model="query" type="search" aria-label="搜索标题或路径" placeholder="搜索标题或路径" />
          <select v-model="view" aria-label="列表视图" @change="save()">
            <option v-for="(label, key) in views" :key="key" :value="key">{{ label }}</option>
          </select>
        </div>
        <button v-if="category || tag" class="facet-clear" title="取消筛选" @click="filter('')">
          {{ category || '#' + tag }}<X />
        </button>
        <button v-for="n in results" :key="n.source" :draggable="canDrag(n.source)"
          @dragstart="startDrag($event, n.source)" @dragend="endDrag" @contextmenu="context($event, n.source)" @keydown="fileKey($event, n.source)" :title="n.source" :aria-current="!picked.size && active === n" :class="{ picked: picked.has(n.source) }" @click="choose($event, n.source, true)">
          <b><Star v-if="favorites.has(n.source)" class="marked" aria-label="已收藏" />{{ n.title }}</b>
          <small v-if="view !== 'title'">{{ scope === 'edited' ? editTime.format(n.modifiedAt) : n.updated }} · {{ n.visibility === 'PUBLIC' ? '公开' : '私人' }}</small>
          <span v-if="view === 'excerpt' && n.excerpt" class="excerpt">{{ n.excerpt }}</span>
        </button>
        <p v-if="!busy && !results.length">{{ failed ? '读取失败' : query ? '没有匹配的文章' : scope === 'favorites' ? '点击正文上方的星标即可收藏' : scope === 'recent' ? '暂无打开记录' : '暂无文章' }}</p>
      </section>
      <div class="reading" @click="followReference">
        <div v-if="cacheWarning" class="recovery" role="alert">
          本机草稿备份或恢复失败，请确认笔记已保存后刷新重试。
          <button @click="cacheWarning = false">知道了</button>
        </div>
        <div v-if="recovery" class="recovery" role="status">
          <span>发现 {{ recoveries.length }} 份未保存草稿 · {{ recovery.title || '未命名' }}
            <small>{{ recovery.source || recovery.folder }} · {{ editTime.format(recovery.time) }}</small>
            {{ recoveryError }}
          </span>
          <button :disabled="recovering || busy" @click="recover">{{
            !recovery.source ? '恢复新笔记' : restoreOriginal ? '恢复草稿' : '恢复为私人副本'
          }}</button>
          <button :disabled="recovering" @click="dismissRecovery">丢弃</button>
        </div>
        <div v-if="tabs.length && (!failed || drafts.length)" ref="strip" class="tabs" aria-label="已打开的文章">
          <div v-for="path in tabs" :key="path" :aria-current="selected === path">
            <button :title="path" @click="selectTab(path)">{{ draftFor(path)?.dirty ? '• ' : '' }}{{ (draftFor(path)?.title ?? bySource.get(path)?.title) }}</button>
            <button :aria-label="'关闭 ' + (draftFor(path)?.title ?? bySource.get(path)?.title)" @click="closeTab(path)"><X /></button>
          </div>
        </div>
        <DraftEditor v-for="draft in drafts" :key="draft.id" v-show="selected === draft.path"
          :cache="cache" :recovered="draft.recovered" :modified-at="bySource.get(draft.path)?.modifiedAt"
          @facets="editFacets(draft.path)"
          :ref="el => el ? editors.set(draft.id, el as InstanceType<typeof DraftEditor>) : editors.delete(draft.id)"
          :active="selected === draft.path" :folder="draft.folder" :initial="draft.initial"
          :position="positions.get(draft.path)" @position="positions.set(draft.path, $event)"
          :favorite="favorites.has(draft.path)" :saving="saving" @favorite="toggleFavorite(draft.path)"
          @label="draft.title = $event" @changed="draft.dirty = $event"
          @saved="(source, title, body, modifiedAt, cover) => savedDraft(draft, source, title, body, modifiedAt, cover)"
          :inert="discarding === draft.id" :refreshing="busy" :external="draft.external" @discard="discardDraft(draft)"
          @finish="removeDraft(draft)" />
      <p v-if="opening">正在打开笔记…</p>
      <article v-else-if="active && !draftFor(selected)" ref="reader" :key="active.source" @scroll="remember">
        <div>
          <aside>
            <small>{{ active.source }} · 只读</small>
            <button :disabled="saving" :aria-pressed="favorites.has(active.source)" @click="toggleFavorite(active.source)">
              <Star :fill="favorites.has(active.source) ? 'currentColor' : 'none'" />
              {{ favorites.has(active.source) ? '取消收藏' : '收藏' }}
            </button>
          </aside>
          <h1>{{ active.title }}</h1>
          <p v-if="editError" role="alert">{{ editError }}</p>
          <NotePreview :body="active.body" />
        </div>
      </article>
      <article v-else-if="!draftFor(selected)"><p>{{ busy ? '正在读取…' : failed ? '读取失败，请刷新重试' : '从列表选择文章开始阅读' }}</p></article>
      </div>
      <LibraryOutline v-if="outline && !focus" :key="selected"
        v-model:panel="panel"
        :body="currentEditor?.body ?? active?.body ?? ''"
        :host="currentEditor ? (currentEditor.reading ? currentEditor.preview : undefined) : reader"
        :line="currentEditor?.textField?.line ?? 0"
        @jump="currentEditor?.textField?.jump($event)" @close="outline = false">
        <div v-if="panel === 'links'" class="backlinks">
          <p v-if="!active">{{ currentEditor ? '首次保存后可查看引用' : '请选择笔记' }}</p>
          <p v-else-if="!backlinks.has(selected)">暂无其他笔记引用此文</p>
          <button v-for="item in backlinks.get(selected)" :key="item.source" @click="open(item)">
            {{ item.title }}<small>{{ item.source }}</small>
          </button>
        </div>
        <NoteProperties v-else-if="active || currentEditor" :note="active" :title="currentEditor?.title ?? active?.title ?? ''"
          v-model:raw="showYaml"
          :editable="!!currentEditor && active?.visibility === 'PRIVATE'" @edit="editFacets(selected)" />
        <p v-else>请选择笔记</p>
      </LibraryOutline>
    </div>
  </div>
</template>

<style scoped>
.import-status {
  position: fixed; bottom: 22px; left: 50%; transform: translateX(-50%); z-index: 10;
  display: flex; gap: 12px; align-items: center; max-width: 85vw; padding: 6px 12px;
  border: 1px solid var(--line); border-radius: 8px; background: var(--surface);
}
.import-status span { max-height: 20vh; overflow: auto; overflow-wrap: anywhere; }
.path-notice {
  position: fixed; bottom: 24px; left: 50%; transform: translateX(-50%); z-index: 10;
  padding: 8px 14px; border: 1px solid var(--line); border-radius: 8px;
  background: var(--surface); color: var(--ink); pointer-events: none;
}
.file-menu { position: fixed; margin: 0; width: 178px; padding: 5px; background: var(--bg); color: var(--ink); border: 1px solid var(--line); border-radius: 8px; box-shadow: 0 5px 20px #0002; }
.file-menu button { width: 100%; justify-content: space-between; }
.file-menu button:disabled { opacity: .5; cursor: default; }
.transfer-error { display: flex; align-items: center; justify-content: center; margin: 0; background: var(--surface); }
dialog { margin: auto; width: min(380px, 92vw); padding: 22px; border: 1px solid var(--line); border-radius: 10px; color: var(--ink); background: var(--bg); }
@media (pointer: coarse), (hover: none) { nav button.open-bin { display: none; } }
.trash-paths { margin: 0; padding-left: 20px; max-height: 28vh; overflow: auto; color: var(--muted); }
button.danger { color: light-dark(#ae332c, #ff938b); }
form button.danger { background: color-mix(in srgb, currentColor 10%, transparent); }
dialog.export-list { width: min(680px, 94vw); padding: 20px; }
.export-list div, .export-list label, .export-list footer { display: flex; align-items: center; gap: 10px; }
.export-list div { justify-content: space-between; margin-bottom: 10px; }
.export-list h2 { margin: 0; font-size: 18px; color: var(--ink); }
.export-list ul { list-style: none; margin: 0 0 14px; padding: 0; max-height: 48vh; overflow: auto; }
.export-list li { border-top: 1px solid var(--line); padding: 10px 0; }
.export-list label { cursor: pointer; }
.export-list input { flex: none; height: auto; accent-color: var(--accent); }
.export-list span { flex: 1; min-width: 0; overflow-wrap: anywhere; }
.export-list small { display: block; font-size: 12px; }
.export-list footer { justify-content: flex-end; }
.export-list .download { background: var(--accent-soft); color: var(--accent); }
.export-list button:disabled { opacity: .5; cursor: default; }
dialog::backdrop { background: #1116; }
form { display: grid; gap: 12px; overflow-wrap: anywhere; }
form div { display: flex; justify-content: flex-end; gap: 8px; }
form .confirm { background: var(--accent-soft); color: var(--accent); }
.facet-form label { display: grid; gap: 6px; }
.settings-tabs { display: flex; gap: 6px; margin-bottom: 16px; padding-bottom: 10px; border-bottom: 1px solid var(--line); }
.settings-tabs button[aria-pressed=true] { background: var(--accent-soft); color: var(--accent); }
.image-options label { display: flex; gap: 8px; align-items: center; }
.image-options select, .image-options input[type=range] { margin-left: auto; }
.image-options input { accent-color: var(--accent); }
.image-options input[type=checkbox] { flex: none; width: 16px; height: 16px; }
.image-options small { color: var(--muted); line-height: 1.6; }
.facet-form .chosen-tags { flex-wrap: wrap; justify-content: flex-start; }
.chosen-tags button { background: var(--surface); padding: 4px 8px; }
form p { margin: 0; }
.library { height: 100dvh; display: flex; flex-direction: column; font-size: 14px; }
header, button, a, .panes { display: flex; }
header, button, a { align-items: center; gap: 8px; }
header { padding: 8px 14px; border-bottom: 1px solid var(--line); }
strong { margin-right: auto; font-size: 17px; }
button, a { background: none; border: none; padding: 9px; border-radius: 6px; cursor: pointer; text-align: left; }
button:hover, a:hover { background: var(--surface); color: var(--accent); }
svg { width: 17px; height: 17px; flex: none; }
.profile { position: relative; }
.profile > button :is(img, svg) { width: 24px; height: 24px; border-radius: 50%; }
.user { max-width: 9em; overflow: hidden; white-space: nowrap; text-overflow: ellipsis; }
.personal {
  position: absolute; right: 0; top: calc(100% + 6px); z-index: 3;
  width: min(256px, 90vw); padding: 8px; overflow-wrap: anywhere;
  background: var(--bg); border: 1px solid var(--line); border-radius: 8px;
  box-shadow: 0 6px 24px #0001;
}
.personal b, .personal small { display: block; margin: 6px 9px; }
.personal button { width: 100%; }
.personal button:disabled { color: var(--muted); cursor: default; background: none; }
.personal button small { margin: 0 0 0 auto; font-size: 12px; }
@media (max-width: 800px) {
  .personal .desktop { display: none; }
}
.panes { flex: 1; min-height: 0; position: relative; }
nav, section, article { overflow: auto; background: var(--bg); }
nav, section { border-right: 1px solid var(--line); padding: 14px 10px; }
nav { width: 215px; background: var(--surface); }
section { width: 285px; }
.facets { border-top: 1px solid var(--line); padding: 4px 0; }
summary { padding: 8px 9px; cursor: pointer; font-weight: 500; }
.tags { display: flex; flex-wrap: wrap; gap: 5px; padding: 4px; }
.tags button { width: auto; max-width: 100%; border: 1px solid var(--line); padding: 5px 7px; font-size: 13px; }
section .facet-clear { display: flex; justify-content: space-between; padding: 7px 10px; background: var(--accent-soft); color: var(--accent); }
.clip { display: flex; align-items: center; font-size: 12px; color: var(--muted); }
.selection { white-space: nowrap; gap: 6px; }
.selection .batch-facets { color: var(--accent); background: var(--accent-soft); }
@media (pointer: coarse), (hover: none) { .selection .batch-facets { display: none; } }
.panes button.picked { box-shadow: inset 3px 0 var(--accent); background: var(--accent-soft); color: var(--accent); }
.entry, section > button { user-select: none; }
.clip span { white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
.clip button { width: auto; margin-left: auto; padding: 5px; }
.tree-heading, .entry { display: flex; align-items: center; }
.tree-heading { margin: 20px 0 6px; justify-content: space-between; }
.tree-heading h2 { margin: 0 9px; }
.tree-heading button { width: auto; font-size: 12px; padding: 6px; }
.entry button { min-width: 0; padding: 7px 4px; gap: 5px; }
.entry:has(.new-folder) { flex-wrap: wrap; }
.new-options {
  position: fixed; z-index: 5; width: 150px; padding: 4px;
  border: 1px solid var(--line); border-radius: 8px;
  background: var(--bg); box-shadow: 0 4px 16px #0002;
}
.new-options button { padding: 8px; font-size: 13px; }
.entry.drop-target { border-radius: 6px; outline: 2px solid var(--accent); outline-offset: -2px; background: var(--accent-soft); }
.entry.drop-target button { background: transparent; }
.entry .folder-name { flex: 1; }
.new-folder { flex: 0 0 100%; padding: 4px; min-width: 0; }
.new-folder input { width: 100%; }
.new-folder small { display: block; padding-top: 5px; }
.entry .add-note { flex: 0 0 28px; justify-content: center; font-size: 20px; line-height: 1; color: var(--muted); }
.entry .add-note:hover, .entry .add-note[aria-expanded=true] { background: var(--accent-soft); color: var(--accent); }
@media (pointer: coarse), (hover: none) { .entry .add-note { display: none; } }
.entry span { white-space: nowrap; text-overflow: ellipsis; overflow: hidden; }
.entry .toggle, .entry i { flex: 0 0 24px; }
.toggle[aria-expanded=true] svg { transform: rotate(90deg); }
nav button, section button { width: 100%; overflow-wrap: anywhere; }
nav button:hover:not([aria-pressed=true], [aria-current=true], .add-note) { background: var(--line); color: var(--ink); }
nav small { margin-left: auto; }
small, p, h2 { color: var(--muted); font-size: 13px; }
h2, p { margin: 24px 10px 10px; }
input, select { height: 36px; border: 1px solid var(--line); border-radius: 6px; background: var(--surface); color: inherit; font: 13px var(--sans); }
input { min-width: 0; flex: 1; padding-inline: 9px; }
select { padding-inline: 6px; cursor: pointer; }
select:hover, select:focus-visible { border-color: var(--accent); }
select:focus-visible { outline: none; box-shadow: inset 0 0 0 1px var(--accent); }
section button { display: grid; gap: 4px; padding: 12px; }
.list-tools { display: flex; gap: 6px; position: sticky; top: -14px; background: var(--bg); padding: 14px 0 10px; margin-top: -14px; }
.compact > button { padding-block: 8px; }
.compact b { overflow: hidden; white-space: nowrap; text-overflow: ellipsis; }
.excerpt { display: -webkit-box; -webkit-box-orient: vertical; -webkit-line-clamp: 2; overflow: hidden; color: var(--ink-soft); font-size: 13px; line-height: 1.6; }
b { font-weight: 500; }
[aria-pressed=true], [aria-current=true] { background: var(--accent-soft); color: var(--accent); }
.reading { display: flex; flex-direction: column; flex: 1; min-width: 0; }
.recovery { display: flex; gap: 6px; align-items: center; background: var(--accent-soft); padding: 6px 12px; font-size: 13px; }
.recovery span { flex: 1; min-width: 0; overflow-wrap: anywhere; }
.recovery small { display: block; }
.recovery button { flex: none; color: var(--accent); }
.backlinks { overflow: auto; padding: 10px; }
.backlinks button { width: 100%; display: grid; gap: 4px; overflow-wrap: anywhere; }
.backlinks small { font-size: 12px; }
.tabs { display: flex; overflow-x: auto; flex: none; border-bottom: 1px solid var(--line); }
.tabs > div { display: flex; flex: none; align-items: center; border-right: 1px solid var(--line); }
.tabs [aria-current=true] { box-shadow: inset 0 -2px var(--accent); }
.tabs button:first-child { display: block; max-width: 180px; overflow: hidden; white-space: nowrap; text-overflow: ellipsis; padding: 12px; }
.tabs svg { width: 14px; height: 14px; }
article { flex: 1; min-width: 0; overflow-wrap: anywhere; }
.marked { width: 14px; height: 14px; color: var(--accent); fill: currentColor; vertical-align: -2px; margin-right: 5px; }
article aside { display: flex; align-items: center; justify-content: space-between; gap: 8px; }
article aside button { flex: none; font-size: 13px; }
article > div { max-width: 820px; margin: auto; padding: 5% 6%; }
h1 { font: 700 30px/1.45 var(--serif); margin: 14px 0 28px; }
pre { white-space: pre-wrap; font: 16px/1.95 var(--sans); }
@media(max-width:900px) {
  nav { position: absolute; inset: 0 auto 0 0; z-index: 2; }
  .user { display: none; }
}
@media(max-width:700px) {
  section { position: absolute; inset: 0 auto 0 0; width: min(285px, 75%); z-index: 1; }
  header { gap: 0; padding: 6px; }
  button, a { padding: 8px; }
}
</style>
