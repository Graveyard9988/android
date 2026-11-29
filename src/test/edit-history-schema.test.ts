import { Database } from 'bun:sqlite'
import { expect, test } from 'bun:test'
import { readFileSync } from 'node:fs'

const schema = readFileSync(new URL('../fork/helpers/EntinyDatabase.kt', import.meta.url), 'utf8')
const archive = readFileSync(new URL('../fork/helpers/archive/ArchiveStore.kt', import.meta.url), 'utf8')

test('edit history queries work on the declared schema', () => {
  const db = new Database(':memory:')
  try {
    const body = schema.match(/"inu_edit_history" to listOf\(([\s\S]*?)\n {8}\),/)![1]
    const definitions = [...body.matchAll(/"([^"]+)"/g)].map(m => m[1])
    db.exec(`CREATE TABLE inu_edit_history(${definitions.join(', ')})`)

    const insert = archive.match(/"(INSERT INTO inu_edit_history\(dialog_id[^"]+)"/)![1]
    db.query(insert).run(10, 42, 'first', 100, '/archive/42.bin', null, null, 101, 77)
    db.query(insert).run(10, 42, 'second', 200, null, null, null, 201, 77)

    const read = archive.match(/fun loadEditHistory\([\s\S]*?"(SELECT [^"]+)"/)![1]
    expect(db.query(read).all(10)).toEqual([
      { date: 100, text: 'first', media_path: '/archive/42.bin', entities: null, media: null, id: 1, msg_id: 42, from_id: 77 },
      { date: 200, text: 'second', media_path: null, entities: null, media: null, id: 2, msg_id: 42, from_id: 77 },
    ])
  } finally {
    db.close()
  }
})
