package desu.inugram.helpers.update

import desu.inugram.core.engines.EngineArchive
import java.io.File
import java.util.UUID

internal object InuNativePackStager {
    fun unpack(archive: File, directory: File, host: String, entry: EnginePackRepository.Entry): File {
        val stage = File(directory, "stage-" + UUID.randomUUID())
        check(stage.mkdir())
        try {
            archive.inputStream().buffered().use { EngineArchive.unpack(it, stage, entry.engine.id, host, entry.version) }
            return stage
        } catch (error: Throwable) {
            stage.deleteRecursively()
            throw error
        }
    }
}
