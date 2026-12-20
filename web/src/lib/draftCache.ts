export type LocalDraft = {
  id: string
  source: string
  folder: string
  title: string
  body: string
  cover?: string
  modifiedAt?: number
  creationId?: string
  time: number
}

type RecordData = { id: string, owner: number, iv: Uint8Array<ArrayBuffer>, data: ArrayBuffer }
const encoder = new TextEncoder()

function openDatabase() {
  return new Promise<IDBDatabase>((resolve, reject) => {
    const request = indexedDB.open('blog.private-drafts', 1)
    request.onupgradeneeded = () => {
      request.result.createObjectStore('drafts', { keyPath: 'id' }).createIndex('owner', 'owner')
    }
    request.onsuccess = () => resolve(request.result)
    request.onerror = () => reject(request.error)
  })
}

async function recoveryKey(owner: number) {
  const response = await fetch('/api/library/recovery-key?accountId=' + owner, {
    method: 'POST', cache: 'no-store', headers: { 'X-Blog-Request': '1' },
  })
  if (!response.ok) throw new Error('无法获取草稿密钥')
  return crypto.subtle.importKey('raw', await response.arrayBuffer(), 'AES-GCM', false, ['encrypt', 'decrypt'])
}

export function createDraftCache(owner: number, unavailable: () => void) {
  let ready: Promise<[IDBDatabase, CryptoKey]> | undefined
  let retryAt = 0
  function connect() {
    if (!ready && Date.now() < retryAt) throw new Error('草稿服务暂不可用')
    ready ??= recoveryKey(owner).then(async (key): Promise<[IDBDatabase, CryptoKey]> =>
      [await openDatabase(), key]).catch(error => {
      retryAt = Date.now() + 5000
      ready = undefined
      throw error
    })
    return ready
  }
  const versions = new Map<string, number>()
  const lockName = (id: string) => 'blog-draft-' + id
  const locks = new Map<string, () => void>()
  function claim(id: string) {
    if (!navigator.locks || locks.has(id)) return
    let release!: () => void
    const held = new Promise<void>(resolve => { release = resolve })
    locks.set(id, release)
    void navigator.locks.request(lockName(id), () => held).catch(() => locks.delete(id))
  }
  function release(id: string) {
    locks.get(id)?.()
    locks.delete(id)
  }
  async function update(id: string, draft?: LocalDraft) {
    const version = (versions.get(id) ?? 0) + 1
    versions.set(id, version)
    if (draft) claim(id)
    try {
      const [db, key] = await connect()
      if (versions.get(id) !== version) return
      const iv = crypto.getRandomValues(new Uint8Array(12))
      const data = draft && await crypto.subtle.encrypt({ name: 'AES-GCM', iv, additionalData: encoder.encode(id) },
        key, encoder.encode(JSON.stringify(draft)))
      // 旧加密任务可能晚于下一次编辑或保存完成。
      if (versions.get(id) !== version) return
      const tx = db.transaction('drafts', 'readwrite')
      const store = tx.objectStore('drafts')
      if (data) store.put({ id, owner, iv, data })
      else store.delete(id)
      await new Promise<void>((resolve, reject) => {
        tx.oncomplete = () => resolve()
        tx.onabort = () => reject(tx.error)
      })
      if (!draft && versions.get(id) === version) release(id)
    } catch { unavailable() }
  }
  async function pending(includeActive = false) {
    const [db, key] = await connect()
    const rows = await new Promise<RecordData[]>((resolve, reject) => {
      const request = db.transaction('drafts').objectStore('drafts').index('owner').getAll(owner)
      request.onsuccess = () => resolve(request.result)
      request.onerror = () => reject(request.error)
    })
    const active = await navigator.locks?.query()
    const drafts: LocalDraft[] = []
    for (const { id, iv, data } of rows) {
      if (!includeActive && active?.held?.some(lock => lock.name === lockName(id))) continue
      try {
        const bytes = await crypto.subtle.decrypt({ name: 'AES-GCM', iv, additionalData: encoder.encode(id) }, key, data)
        drafts.push(JSON.parse(new TextDecoder().decode(bytes)))
      } catch (error) {
        unavailable()
        if (includeActive) throw error
      }
    }
    return drafts.sort((a, b) => b.time - a.time)
  }
  return { owner, pending, update, release }
}

export type DraftCache = ReturnType<typeof createDraftCache>
