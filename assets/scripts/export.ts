import { createHash } from 'node:crypto'
import fs from 'node:fs/promises'
import { join, relative } from 'node:path'
import { patchesDir, rootDir, worktreeDir } from './config.js'
import { readPinnedUpstreamCommit, resolveFromRoot, success, writePinnedUpstreamCommit } from './lib.js'
import { formatManifest, generatePatch, git, gitBackend, jj, needsGitDiff, patchFingerprint, readStackState, stackChanges, stackFile, stackMetadata, validatePatchPath, writeStackState, type PatchMetadata } from './patch-stack.js'

const args = process.argv.slice(2)
const option = (name: string) => args.find(arg => arg.startsWith(name + '='))?.slice(name.length + 1)
const check = args.includes('--check')
const repo = resolveFromRoot(args.find(arg => !arg.startsWith('--')), worktreeDir)
const tip = option('--tip') ?? 'inugram'
const unknownOption = args.find(arg => arg.startsWith('--') && arg !== '--check' && !arg.startsWith('--tip='))
if (unknownOption) throw new Error('Unknown export option: ' + unknownOption)
const backend = gitBackend(repo)
const base = await readPinnedUpstreamCommit()
const state = await readStackState(backend)
if (!state) throw new Error('Run bun run setup to initialize the Jujutsu stack')
if (jj(repo, '--ignore-working-copy', 'log', '-r', `(${state.base}..${tip}) & conflicts()`, '--count') !== '0') {
  throw new Error('Resolve every stack conflict before exporting')
}
const changes = stackChanges(repo, state.base, tip)

const metadata = new Map<string, PatchMetadata>()
const head = changes.at(-1)
if (!head) throw new Error('Refusing to export an empty stack')
const commitMetadata = stackMetadata(backend, state.base, head.commit)
const entries = changes.map(change => {
  const path = state.names[change.id]
  if (!path) throw new Error(`No patch path registered for ${change.id}. Use bun run patch.`)
  validatePatchPath(path)
  if (metadata.has(path)) throw new Error(`Duplicate patch path: ${path}`)
  const item = commitMetadata.get(change.commit)
  if (!item) throw new Error('Missing commit metadata for ' + path)
  metadata.set(path, item)
  return { ...change, path }
})

const manifestPath = join(rootDir, 'patches.toml')
const manifest = formatManifest(metadata)
const read = (path: string) => fs.readFile(path, 'utf8').catch(error => {
  if (error.code !== 'ENOENT') throw error
  return ''
})
const stale: string[] = []
for (const group of await fs.readdir(patchesDir, { withFileTypes: true })) {
  if (!group.isDirectory()) continue
  for (const name of await fs.readdir(join(patchesDir, group.name))) {
    const path = `${group.name}/${name}`
    if (name.endsWith('.patch') && !metadata.has(path)) stale.push(path)
  }
}
if (check && (stale.length || base !== state.base || await read(manifestPath) !== manifest)) {
  throw new Error('Patch files, manifest or base differ from the Jujutsu stack. Run bun run export.')
}

const cachePath = stackFile(backend, 'inu-jj-export-cache.json')
type CacheEntry = { commit: string, hash: string }
const hash = (contents: string) => createHash('sha256').update(contents).digest('hex')
const cacheVersion = '1 ' + jj(repo, '--version') + ' ' + git(backend, '--version')
const previous = JSON.parse(await read(cachePath) || '{}') as { version?: string, entries?: Record<string, CacheEntry> }
const cache = previous.version === cacheVersion ? previous.entries ?? {} : {}
const next: Record<string, CacheEntry> = {}
for (const { path, commit } of entries) {
  const target = join(patchesDir, path)
  const current = await read(target)
  const cached = cache[path]
  if (cached?.commit === commit && cached.hash === hash(current)
    && !needsGitDiff(current)) {
    next[path] = cached
    continue
  }
  const patch = generatePatch(repo, backend, commit)
  if (patch !== current) {
    if (check) throw new Error(`${relative(rootDir, target)} differs from the Jujutsu stack`)
    await fs.mkdir(join(patchesDir, path.split('/')[0]), { recursive: true })
    await fs.writeFile(target, patch)
  }
  next[path] = { commit, hash: hash(patch) }
}
if (!check) {
  for (const path of stale) await fs.unlink(join(patchesDir, path))
  await fs.writeFile(manifestPath, manifest)
  await writePinnedUpstreamCommit(state.base)
  await fs.writeFile(cachePath, JSON.stringify({ version: cacheVersion, entries: next }))
  state.published = await patchFingerprint([...metadata.keys()], manifest)
  await writeStackState(backend, state)
}
success(`${check ? 'Verified' : 'Exported'} ${entries.length} Jujutsu patches`)
