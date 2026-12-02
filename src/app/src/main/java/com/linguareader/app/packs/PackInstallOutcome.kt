package com.linguareader.app.packs

import android.net.Uri
import com.linguareader.shared.packs.BundleMember
import com.linguareader.shared.packs.InstalledPack
import com.linguareader.shared.packs.PackManifest
import java.io.Closeable
import java.io.File

data class PackMemberResult(val member: BundleMember, val error: String? = null)

data class PackInstallOutcome(
    val installed: InstalledPack,
    val members: List<PackMemberResult>,
    val dictionaryChanged: Boolean
) {
    val failedMembers: List<PackMemberResult> get() = members.filter { it.error != null }
}

/** Private copies stay valid until the preview is dismissed or installation finishes. */
class PackPreview internal constructor(
    val manifest: PackManifest,
    val source: Uri,
    val dictionaryExample: Pair<String, String>?,
    val voiceSample: File?,
    private val directory: File
) : Closeable {
    override fun close() {
        directory.deleteRecursively()
    }
}
