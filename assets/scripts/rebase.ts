import { worktreeDir } from './config.js'
import { cd, step, success, warn } from './lib.js'
import { git, gitBackend, jj, readStackState, stackChanges, writeStackState } from './patch-stack.js'

const target = process.argv[2]
if (!target) throw new Error("New upstream commit or 'latest' required")
const backend = gitBackend(worktreeDir)
const state = await readStackState(backend)
if (!state) throw new Error('Run bun run setup first')
const countConflicts = (base: string) =>
  jj(worktreeDir, '--ignore-working-copy', 'log', '-r', '(' + base + '..inugram) & conflicts()', '--count')
if (countConflicts(state.base) !== '0') throw new Error('Resolve the existing stack conflicts first')
if (jj(worktreeDir, 'log', '-r', '@', '--no-graph', '-T', 'empty') !== 'true') {
  throw new Error('Save your current change before rebasing')
}
const [first] = stackChanges(worktreeDir, state.base)
if (!first) throw new Error('The stack is empty')
step('Fetching upstream')
await cd(backend)`git fetch upstream`
const commit = git(backend, 'rev-parse', '--verify', (target === 'latest' ? 'upstream/HEAD' : target) + '^{commit}')
step('Rebasing stack onto ' + commit)
jj(worktreeDir, 'rebase', '-s', first.commit, '-o', commit)
state.base = commit
await writeStackState(backend, state)
if (countConflicts(commit) !== '0') {
  warn('Resolve conflicts listed by jj log -r "roots(conflicts() & ::inugram)", then run bun run export')
  process.exitCode = 1
} else {
  success('Rebased onto ' + commit + '. Run bun run export to publish the new base.')
}
