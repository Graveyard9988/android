import { spawnSync } from 'node:child_process'
import fs from 'node:fs/promises'
import { join } from 'node:path'
import { worktreeDir as stackWorktreeDir, ICON_SETS, loadIconPack, rootDir } from './config.js'
import { generateGrants } from './generate-grants.js'
import { generateTl } from './generate-tl.js'
import { importPatchCommits, setupPatchStack } from './import-patches.js'
import { applyPatch, git, jj, readManifest } from './patch-stack.js'
import {
  applySubmodulePatches,
  cd,
  cloneUpstream,
  configureGitLineEndings,
  ensureDir,
  ensureGitExclude,
  ensureUpstreamRemote,
  hasGitRepo,
  linkForkSource,
  prepareVendoredCrates,
  readPinnedUpstreamCommit,
  step,
  success,
  syncSubmodules,
} from './lib.js'
import { svgBodyToVectorDrawable } from './svg-to-vector.js'

const args = process.argv.slice(2)
const force = args.includes('--force')
const ci = args.includes('--ci')
const noSubmodules = args.includes('--no-submodules')
const pluginless = args.includes('--pluginless')
const worktreeDir = pluginless ? join(rootDir, 'worktree-pluginless') : stackWorktreeDir
const excludedSubmodules = pluginless ? ['TMessagesProj_App/jni/lsplant'] : []

async function preparePluginlessCheckout(source: string, target: string, tip: string) {
  const marker = join(target, '.git', 'entiny-build-checkout')
  const marked = await fs.stat(marker).then(() => true, () => false)
  if (!marked) {
    if (await fs.stat(target).then(() => true, () => false)) {
      throw new Error('Build checkout already exists without a setup marker: ' + target)
    }
    git(rootDir, 'clone', '--shared', '--no-checkout', '-c', 'core.autocrlf=false', '-c', 'core.eol=lf',
      '-c', 'core.longpaths=true', '--', source, target)
    git(target, 'checkout', '--detach', tip)
    await fs.writeFile(marker, '')
    return
  }
  const dirty = git(target, 'status', '--porcelain', '--ignore-submodules=all')
  const staged = git(target, 'diff', '--cached', '--name-only', '--ignore-submodules=none')
  if (dirty || staged) throw new Error('Build checkout has local edits:\n' + (dirty || staged))
  if (git(target, 'rev-parse', 'HEAD') === tip) return
  git(target, 'checkout', '--detach', tip)
}

async function ensureStackWorktree(commit: string) {
  if (!hasGitRepo(stackWorktreeDir)) {
    await cloneUpstream(stackWorktreeDir, commit)
    return
  }
  step(`Reusing stack in ${stackWorktreeDir}`)
  await configureGitLineEndings(stackWorktreeDir)
  await ensureUpstreamRemote(stackWorktreeDir)
}

async function generateIconDrawables(repoDir: string) {
  const outDir = join(repoDir, 'TMessagesProj/src/main/res/drawable')
  await ensureDir(outDir)
  let dirty = false
  for (const [prefix, { options, icons, filePrefix }] of Object.entries(ICON_SETS)) {
    const pack = loadIconPack(prefix)
    for (const name of icons) {
      const icon = pack.icons[name]
      if (!icon) throw new Error(`Icon not found: ${prefix}:${name}`)

      const xml = svgBodyToVectorDrawable(icon.body, icon.width ?? pack.width ?? 16, icon.height ?? pack.height ?? 16, options)
      const fileName = `${filePrefix ?? `inu_${prefix.replaceAll('-', '_')}`}_${name.replaceAll('-', '_')}.xml`
      const absPath = join(outDir, fileName)
      const stat = await fs.lstat(absPath).catch(() => null)

      if (stat?.isSymbolicLink()) {
        await fs.unlink(absPath)
      }

      const current = stat?.isFile() ? await fs.readFile(absPath, 'utf8').catch(() => null) : null
      if (current !== xml) {
        step(`Generating ${fileName}`)
        await fs.writeFile(absPath, xml)
        dirty = true
      }
      await ensureGitExclude(repoDir, `TMessagesProj/src/main/res/drawable/${fileName}`)
    }
  }
  return dirty
}

async function writeExcludedFile(name: string, contents: string) {
  await ensureGitExclude(worktreeDir, name)
  const target = join(worktreeDir, name)
  if (await fs.readFile(target, 'utf8').catch(() => null) === contents) return false
  await fs.writeFile(target, contents)
  return true
}

async function ensureAdGuardFilter() {
  // AdGuard URL Tracking filter (list 17). Bundled as an asset; gitignored.
  const target = join(rootDir, 'src/res/assets/adguard_url_tracking.txt')
  if (await fs.stat(target).then(() => true, () => false)) return
  const url = 'https://filters.adtidy.org/android/filters/17.txt'
  step(`Downloading AdGuard URL Tracking filter -> ${target}`)
  const res = await fetch(url)
  if (!res.ok) throw new Error(`Failed to download ${url}: ${res.status} ${res.statusText}`)
  await ensureDir(join(rootDir, 'src/res/assets'))
  await fs.writeFile(target, await res.text())
}

const commit = await readPinnedUpstreamCommit()
const patches = await readManifest()


if (ci) {
  if (hasGitRepo(worktreeDir)) throw new Error('--ci needs a fresh worktree: ' + worktreeDir)
  await cloneUpstream(worktreeDir, commit, true)
  for (const entry of patches.keys()) {
    if (pluginless && entry === 'feature/plugins.patch') continue
    step('Applying ' + entry)
    await applyPatch(worktreeDir, entry, undefined, pluginless)
  }
} else {
  await ensureStackWorktree(commit)
  const known = spawnSync('git', ['cat-file', '-e', commit + '^{commit}'], { cwd: stackWorktreeDir })
  if (known.error) throw known.error
  if (known.status !== 0) {
    const repo = cd(stackWorktreeDir)
    await repo`git fetch upstream ${commit}`
  }
  await setupPatchStack(stackWorktreeDir, commit, patches, force)
  if (jj(stackWorktreeDir, '--ignore-working-copy', 'log', '-r', 'conflicts() & (::inugram | @)', '--count') !== '0') {
    throw new Error('Resolve Jujutsu stack conflicts before preparing the workspace')
  }
  if (pluginless) {
    patches.delete('feature/plugins.patch')
    const tip = (await importPatchCommits(stackWorktreeDir, commit, patches, true)).at(-1) ?? commit
    await preparePluginlessCheckout(stackWorktreeDir, worktreeDir, tip)
  }
}

const configuredBuild = await writeExcludedFile('inu-build.properties', `inu.pluginless=${pluginless}\n`)
const taggedCache = await writeExcludedFile('CACHEDIR.TAG', [
  'Signature: 8a477f597d28d172789f06886806bc55',
  '# This file is a cache directory tag created by inugram setup.',
  '# For information about cache directory tags, see:',
  '#\thttps://bford.info/cachedir/',
  '',
].join('\n'))
const syncedSubmodules = noSubmodules ? false : await syncSubmodules(worktreeDir, excludedSubmodules, ci)
const patchedSubmodules = noSubmodules ? false : await applySubmodulePatches(worktreeDir, excludedSubmodules)
const vendoredCrates = await prepareVendoredCrates()
await ensureAdGuardFilter()
await ensureGitExclude(worktreeDir, '.kotlin')
await ensureGitExclude(worktreeDir, '.cxx')
if (!pluginless) await cd(worktreeDir)`git config submodule.TMessagesProj_App/jni/lsplant.ignore dirty`
await cd(worktreeDir)`git config submodule.TMessagesProj/jni/wallet-engine.ignore dirty`
const linkedAny = await linkForkSource(worktreeDir, pluginless)
const generatedAny = await generateIconDrawables(worktreeDir)
const generatedTl = pluginless ? false : await generateTl()
const generatedGrants = pluginless ? false : await generateGrants()
success(configuredBuild || taggedCache || linkedAny || generatedAny || generatedTl || generatedGrants || syncedSubmodules || patchedSubmodules || vendoredCrates ? 'Setup complete' : 'Up to date')
