import fs from 'node:fs/promises'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import { applyPatch, command, formatManifest, git, jj, patchFingerprint, readStackState, stackBookmark, stackChanges, writeStackState, type PatchMetadata } from './patch-stack.js'

export async function importPatchCommits(repo: string, base: string, patches: Map<string, PatchMetadata>, pluginless = false) {
  const scratch = await fs.mkdtemp(join(tmpdir(), 'entiny-patch-index-'))
  const env = { ...process.env, GIT_INDEX_FILE: join(scratch, 'index') }
  let parent = base
  const commits: string[] = []
  try {
    command(repo, 'git', ['read-tree', base], { env })
    for (const [path, metadata] of patches) {
      try {
        await applyPatch(repo, path, env, pluginless)
      } catch (error) {
        throw new Error('Could not import ' + path, { cause: error })
      }
      const tree = command(repo, 'git', ['write-tree'], { env }).trim()
      const sep = metadata.author.lastIndexOf(' ')
      const name = metadata.author.slice(0, sep)
      const email = metadata.author.slice(sep + 1)
      parent = command(repo, 'git', ['-c', 'commit.gpgsign=false', 'commit-tree', tree, '-p', parent, '-F', '-'], {
        input: metadata.message + '\n',
        env: {
          ...env,
          GIT_AUTHOR_NAME: name,
          GIT_AUTHOR_EMAIL: email,
          GIT_AUTHOR_DATE: metadata.date,
          GIT_COMMITTER_NAME: name,
          GIT_COMMITTER_EMAIL: email,
          GIT_COMMITTER_DATE: metadata.date,
        },
      }).trim()
      commits.push(parent)
    }
    return commits
  } finally {
    await fs.rm(scratch, { recursive: true, force: true })
  }
}

export async function setupPatchStack(repo: string, base: string, patches: Map<string, PatchMetadata>, force: boolean) {
  const paths = [...patches.keys()]
  const published = await patchFingerprint(paths, formatManifest(patches))
  const sameOrder = (actual: string[]) => actual.length === paths.length && actual.every((path, i) => path === paths[i])
  const state = await readStackState(repo)
  const initialized = await fs.stat(join(repo, '.jj')).then(() => true, () => false)
  if (state && !force) {
    if (state.base !== base || state.published !== published || !sameOrder(stackChanges(repo, base).map(change => state.names[change.id]))) {
      throw new Error('Local stack differs from patches.toml. Export it or run setup --force.')
    }
    return
  }

  const dirty = git(repo, 'status', '--porcelain', '--ignore-submodules=all')
  const staged = git(repo, 'diff', '--cached', '--name-only', '--ignore-submodules=none')
  if (dirty || staged) throw new Error('Worktree must be clean before setup:\n' + (dirty || staged))

  const existing = git(repo, 'for-each-ref', '--format=%(refname)', 'refs/heads/' + stackBookmark)
  if (existing && !force) throw new Error('Existing inugram branch has no stack metadata. Inspect it before running setup --force.')
  const commits = await importPatchCommits(repo, base, patches)

  if (!initialized) {
    const tip = commits.at(-1) ?? base
    if (git(repo, 'branch', '--show-current') !== stackBookmark || git(repo, 'rev-parse', 'HEAD') !== tip) {
      git(repo, 'checkout', '-B', stackBookmark, tip)
    }
    jj(repo, 'git', 'init', '--colocate')
  } else {
    if (force && jj(repo, 'log', '-r', '@', '--no-graph', '-T', 'empty') !== 'true') {
      throw new Error('Save the current Jujutsu change before running setup --force')
    }
    const ref = 'refs/heads/' + stackBookmark
    git(repo, 'update-ref', ref, commits.at(-1) ?? base)
    jj(repo, 'git', 'import')
    jj(repo, 'new', stackBookmark)
  }
  const changes = stackChanges(repo, base)
  if (changes.length !== paths.length || changes.some((change, index) => change.commit !== commits[index])) {
    throw new Error('Imported Jujutsu history differs from patches.toml')
  }
  await writeStackState(repo, { base, published, names: Object.fromEntries(changes.map((change, index) => [change.id, paths[index]])) })
}
