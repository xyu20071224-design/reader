package com.linguareader.app.translation

import android.util.AtomicFile
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING

/** Android rename replaces its destination. Host File.renameTo on Windows does not.
 * Keep the platform's staging, recovery, cancellation and read-back logic intact. */
@Implements(AtomicFile::class, minSdk = 30)
class ShadowAtomicRename {
    companion object {
        @JvmStatic
        @Implementation
        fun rename(source: File, target: File) {
            Files.move(source.toPath(), target.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
        }
    }
}
