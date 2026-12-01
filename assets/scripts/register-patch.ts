import { worktreeDir } from './config.js'
import { git, gitBackend, jj, readStackState, stackBookmark, stackChanges, validatePatchPath, writeStackState } from './patch-stack.js'

const [path, revision = '@-'] = process.argv.slice(2)
if (!path) throw new Error('Usage: bun run patch -- entiny/<name>.patch [revision]')
validatePatchPath(path)
if (!path.startsWith('entiny/')) throw new Error('New and taken-over patches belong in entiny/')
const backend = gitBackend(worktreeDir)
const state = await readStackState(backend)
if (!state) throw new Error('Run bun run setup first')
const stack = stackChanges(worktreeDir, state.base)
const value = jj(worktreeDir, '--ignore-working-copy', 'log', '-r', revision, '--no-graph', '-T', 'commit_id ++ " " ++ change_id ++ "\\n"')
if (!/^[a-f0-9]{40} [a-z]+$/.test(value)) throw new Error('Expected exactly one change')
const [commit, id] = value.split(' ')
if (stack.some(change => change.id !== id && state.names[change.id] === path)) throw new Error(`Patch already exists: ${path}`)
if (!stack.some(change => change.id === id)) {
  const tip = stack.at(-1)?.commit ?? state.base
  if (git(backend, 'rev-list', '--parents', '-1', commit) !== `${commit} ${tip}`) {
    throw new Error('A new patch must directly follow the stack bookmark')
  }
  jj(worktreeDir, '--ignore-working-copy', 'bookmark', 'set', stackBookmark, '-r', commit)
}
state.names[id] = path
await writeStackState(backend, state)
