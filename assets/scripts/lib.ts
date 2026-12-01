import { createHash } from 'node:crypto'
import { existsSync } from 'node:fs'
import fs from 'node:fs/promises'
import { tmpdir } from 'node:os'
import { basename, dirname, isAbsolute, join, relative, resolve } from 'node:path'
import { execFileSync, execSync } from 'node:child_process'
import { glob } from 'tinyglobby'
import { $, chalk, quote } from 'zx'
import {
  forkSyncFiles,
  nativeVendorDir,
  rootDir,
  skippedSubmodules,
  submodulePatches,
  upstreamCommitFile,
  upstreamUrl,
  vendoredCrates,
} from './config.js'

$.verbose = false
if (process.platform === 'win32') {
  $.shell = 'cmd.exe'
  $.prefix = 'chcp 65001 >nul & '
  // bash-style $'...' (backslash paths, pathspec magic) means nothing to cmd.exe; double-quote those instead
  $.quote = (arg: string) => {
    const q = quote(arg)
    return q.startsWith("$'") ? `"${arg.replaceAll('"', '""')}"` : q
  }
}

export function step(message: string) {
  console.log(`${chalk.blue('==>')} ${message}`)
}

export function success(message: string) {
  console.log(`${chalk.green('ok')} ${message}`)
}

export function warn(message: string) {
  console.log(`${chalk.yellow('warn')} ${message}`)
}

export function cd(cwd: string) {
  return $({ cwd })
}

export function resolveFromRoot(input: string | undefined, fallback?: string) {
  if (!input) {
    if (fallback) {
      return fallback
    }
    throw new Error('Missing required path argument')
  }
  return isAbsolute(input) ? input : resolve(rootDir, input)
}

export async function readPinnedUpstreamCommit() {
  const value = (await fs.readFile(upstreamCommitFile, 'utf8')).trim()
  if (!/^[0-9a-f]{7,40}$/i.test(value)) {
    throw new Error(`Set ${relative(rootDir, upstreamCommitFile)} to a real commit hash first`)
  }
  return value
}

export async function writePinnedUpstreamCommit(commit: string) {
  await fs.writeFile(upstreamCommitFile, `${commit}\n`)
}

export async function ensureEmptyCloneTarget(targetDir: string) {
  if (!existsSync(targetDir)) {
    return
  }
  const entries = await fs.readdir(targetDir)
  if (entries.length > 0 && !entries.includes('.git')) {
    throw new Error(`Target exists and is not empty: ${targetDir}`)
  }
}

export async function ensureDir(dir: string) {
  await fs.mkdir(dir, { recursive: true })
}

export async function configureGitLineEndings(repoDir: string) {
  const git = cd(repoDir)
  await git`git config core.autocrlf false`
  await git`git config core.eol lf`
  await git`git config core.longpaths true`
}

export async function cloneUpstream(targetDir: string, commit: string, shallow = false) {
  await ensureEmptyCloneTarget(targetDir)
  if (shallow) {
    step(`Fetching upstream ${commit} into ${targetDir}`)
    await ensureDir(targetDir)
    const git = cd(targetDir)
    await git`git init -q`
    await git`git remote add upstream ${upstreamUrl}`
    await git`git fetch --depth 1 upstream ${commit}`
    await git`git checkout FETCH_HEAD`
    return
  }
  if (!existsSync(join(targetDir, '.git'))) {
    step(`Cloning upstream into ${targetDir}`)
    execSync(`git clone -c core.autocrlf=false -c core.eol=lf "${upstreamUrl}" "${targetDir}"`, { cwd: rootDir, stdio: 'inherit' })
  } else {
    step(`Reusing existing checkout in ${targetDir}`)
  }
  await configureGitLineEndings(targetDir)
  await ensureUpstreamRemote(targetDir)
  const git = cd(targetDir)
  step(`Checking out ${commit}`)
  await git`git checkout ${commit}`
}

export async function ensureUpstreamRemote(repoDir: string) {
  const git = cd(repoDir)
  const remotes = (await git`git remote`)
    .stdout
    .split(/\r?\n/)
    .map(line => line.trim())
    .filter(Boolean)

  if (remotes.includes('upstream')) {
    return
  }

  if (remotes.includes('origin')) {
    step('Renaming origin remote to upstream')
    await git`git remote rename origin upstream`
    return
  }

  step('Adding upstream remote')
  await git`git remote add upstream ${upstreamUrl}`
}

export async function syncSubmodules(repoDir: string, excludedSubmodules: string[] = [], shallow = false) {
  if (!existsSync(join(repoDir, '.gitmodules'))) {
    return false
  }

  const git = cd(repoDir)
  // explicit paths instead of :(exclude) pathspecs: zx quotes those as $'...', which Windows shells reject
  const paths = (await git`git config -f .gitmodules --get-regexp path`).stdout
    .split(/\r?\n/)
    .map(line => line.split(' ')[1])
    .filter(path => path && !excludedSubmodules.includes(path))
  if (paths.length === 0) {
    return false
  }
  // status prefixes: ' ' in sync, '-' uninitialized, '+' sha mismatch, 'U' conflicted
  const stale = (await git`git submodule status -- ${paths}`)
    .stdout
    .split(/\r?\n/)
    .filter(line => line.length > 0 && line[0] !== ' ')

  if (stale.length === 0) {
    return false
  }

  // a patched working tree blocks checking out the new pin; applySubmodulePatches reapplies them
  const stalePaths = new Set(stale.map(line => line.slice(1).trim().split(/\s+/)[1]))
  for (const { submodule, patch } of [...submodulePatches].reverse()) {
    if (!stalePaths.has(submodule)) continue
    const submoduleGit = cd(join(repoDir, submodule))
    const applied = await submoduleGit`git apply --reverse --check ${patch}`.nothrow().quiet()
    if (applied.exitCode === 0) await submoduleGit`git apply --reverse ${patch}`
  }

  step(`Syncing ${stale.length} submodule(s), this will take a while`)
  const skips = ['-c', 'core.longpaths=true', ...skippedSubmodules.flatMap(name => ['-c', `submodule.${name}.update=none`])]
  const depth = shallow ? ['--depth', '1'] : ['--filter=blob:none']
  await git`git ${skips} submodule update --init --recursive ${depth} -- ${paths}`
  return true
}

export async function applySubmodulePatches(repoDir: string, excludedSubmodules: string[] = []) {
  let appliedAny = false

  for (const [submodule, entries] of Map.groupBy(submodulePatches, it => it.submodule)) {
    if (excludedSubmodules.includes(submodule)) continue
    const dir = join(repoDir, submodule)
    if (!existsSync(dir)) continue

    const patches = entries.map(it => it.patch)
    const state = await getSubmodulePatchState(dir, patches)
    if (state === 'applied') continue
    if (state === 'modified') {
      throw new Error(`${submodule} has changes to patched files that match neither its pin nor its patches`)
    }

    step(`Patching ${submodule}`)
    for (const patch of patches) await cd(dir)`git apply ${patch}`
    appliedAny = true
  }

  return appliedAny
}

// a submodule's patches can overlap, so a single one may neither apply nor reverse on its own
async function getSubmodulePatchState(dir: string, patches: string[]) {
  const texts = await Promise.all(patches.map(patch => fs.readFile(patch, 'utf8')))
  const paths = [...new Set(texts.flatMap(text => [...text.matchAll(/^diff --git a\/(\S+) b\/(\S+)$/gm)].flatMap(m => [m[1], m[2]])))]
  const indexDir = await fs.mkdtemp(join(tmpdir(), 'inu-index-'))
  try {
    const expected = $({ cwd: dir, env: { ...process.env, GIT_INDEX_FILE: join(indexDir, 'expected') } })
    await expected`git read-tree HEAD`
    for (const patch of patches) await expected`git apply --cached ${patch}`

    const actual = $({ cwd: dir, env: { ...process.env, GIT_INDEX_FILE: join(indexDir, 'actual') } })
    await actual`git read-tree HEAD`
    await actual`git update-index --add --remove -- ${paths}`

    const actualTree = (await actual`git write-tree`).stdout.trim()
    if (actualTree === (await expected`git write-tree`).stdout.trim()) return 'applied'
    if (actualTree === execFileSync('git', ['rev-parse', 'HEAD^{tree}'], { cwd: dir, encoding: 'utf8' }).trim()) return 'pristine'
    return 'modified'
  } finally {
    await fs.rm(indexDir, { recursive: true, force: true })
  }
}

export async function prepareVendoredCrates() {
  let preparedAny = false

  for (const crate of vendoredCrates) {
    const dir = join(nativeVendorDir, `${crate.name}-${crate.version}`)
    const stampFile = join(dir, '.inu-stamp')
    const patch = await fs.readFile(crate.patch)
    const stamp = createHash('sha256').update(crate.sha256).update(patch).digest('hex')
    if (await fs.readFile(stampFile, 'utf8').catch(() => null) === stamp) continue

    step(`Vendoring ${crate.name} ${crate.version}`)
    const url = `https://static.crates.io/crates/${crate.name}/${crate.name}-${crate.version}.crate`
    const res = await fetch(url)
    if (!res.ok) throw new Error(`Failed to download ${url}: ${res.status} ${res.statusText}`)
    const archive = Buffer.from(await res.arrayBuffer())
    const actual = createHash('sha256').update(archive).digest('hex')
    if (actual !== crate.sha256) throw new Error(`${crate.name} ${crate.version}: sha256 ${actual}, expected ${crate.sha256}`)

    await fs.rm(dir, { recursive: true, force: true })
    await ensureDir(nativeVendorDir)
    await $({ cwd: nativeVendorDir, input: archive })`tar -xzf -`
    await $({ cwd: dir })`patch -s -p1 -i ${crate.patch}`
    await fs.writeFile(stampFile, stamp)
    preparedAny = true
  }

  return preparedAny
}

export function hasGitRepo(repoDir: string) {
  return existsSync(join(repoDir, '.git'))
}

async function ensureSymlink(targetPath: string, srcPath: string, type: 'dir' | 'file') {
  await ensureDir(dirname(targetPath))

  const stat = await fs.lstat(targetPath).catch(() => null)
  if (stat) {
    if (stat.isSymbolicLink()) {
      const currentTarget = resolve(dirname(targetPath), await fs.readlink(targetPath))
      if (currentTarget === srcPath) return false
    }

    if (!stat.isSymbolicLink()) throw new Error('Expected a free path for the fork link: ' + targetPath)
    await fs.unlink(targetPath)
  }

  await fs.symlink(relative(dirname(targetPath), srcPath), targetPath, type)
  return true
}

interface ResolvedLink {
  sourcePath: string
  repoRelativeTarget: string
  type: 'dir' | 'file'
}

async function linkForkEntry(repoDir: string, entry: ResolvedLink, skip = false) {
  const targetPath = join(repoDir, entry.repoRelativeTarget)
  if (skip) {
    const stat = await fs.lstat(targetPath).catch(() => null)
    if (!stat?.isSymbolicLink() || resolve(dirname(targetPath), await fs.readlink(targetPath)) !== entry.sourcePath) return false
    await fs.unlink(targetPath)
    return true
  }
  await ensureGitExclude(repoDir, entry.repoRelativeTarget)
  const created = await ensureSymlink(targetPath, entry.sourcePath, entry.type)
  if (created) {
    step(`Symlinking ${targetPath}`)
  }

  return created
}

async function pruneDeadForkLinks(dir: string) {
  const names = await fs.readdir(dir).catch(() => [] as string[])
  let pruned = false
  for (const name of names) {
    const path = join(dir, name)
    const stat = await fs.lstat(path).catch(() => null)
    if (!stat?.isSymbolicLink() || existsSync(path)) continue
    const target = resolve(dirname(path), await fs.readlink(path))
    if (!target.startsWith(rootDir)) continue
    await fs.unlink(path)
    step(`Removing dead link ${path}`)
    pruned = true
  }
  return pruned
}

export async function linkForkSource(repoDir: string, pluginless = false) {
  let dirty = false
  const oldSourceRoot = join(repoDir, 'TMessagesProj/src/main/kotlin/desu/inugram')
  const oldSourceStat = await fs.lstat(oldSourceRoot).catch(() => null)
  if (oldSourceStat?.isSymbolicLink()
    && resolve(dirname(oldSourceRoot), await fs.readlink(oldSourceRoot)) === join(rootDir, 'src/fork')) {
    await fs.unlink(oldSourceRoot)
    dirty = true
  }

  for (const entry of forkSyncFiles) {
    if (entry.directory) {
      const created = await linkForkEntry(repoDir, {
        sourcePath: resolve(rootDir, entry.source),
        repoRelativeTarget: entry.target,
        type: 'dir',
      }, pluginless && entry.pluginsOnly)
      dirty ||= created
      continue
    }

    dirty ||= await pruneDeadForkLinks(join(repoDir, entry.target))
    const matches = await glob(entry.source, { cwd: rootDir, absolute: true, onlyFiles: true })
    for (const sourcePath of matches) {
      const created = await linkForkEntry(repoDir, {
        sourcePath,
        repoRelativeTarget: join(entry.target, basename(sourcePath)),
        type: 'file',
      }, pluginless && entry.pluginsOnly)
      dirty ||= created
    }
  }

  return dirty
}

export async function ensureGitExclude(repoDir: string, repoRelativePath: string) {
  const excludeFile = join(repoDir, '.git', 'info', 'exclude')
  const entry = repoRelativePath.replaceAll('\\', '/')
  const current = await fs.readFile(excludeFile, 'utf8').catch(() => '')
  const lines = current.split(/\r?\n/)

  if (lines.includes(entry)) {
    return
  }

  step(`Adding ${entry} to .git/info/exclude`)
  const next = current.length === 0 || current.endsWith('\n')
    ? `${current}${entry}\n`
    : `${current}\n${entry}\n`
  await fs.writeFile(excludeFile, next)
}
