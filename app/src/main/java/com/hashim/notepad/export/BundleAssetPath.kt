package com.hashim.notepad.export

import java.io.File

/** Validates and resolves files extracted from the bundle's assets/ directory. */
internal object BundleAssetPath {
    private const val ASSET_PREFIX = "assets/"

    /**
     * Returns a canonical destination strictly beneath [assetDir].
     *
     * Backslashes are treated as separators for validation as well as forward slashes so a
     * bundle cannot become unsafe when handled on a different Java platform.
     */
    fun destination(assetDir: File, entryName: String): File {
        require(entryName.startsWith(ASSET_PREFIX)) { "Not an asset entry: $entryName" }
        val name = entryName.removePrefix(ASSET_PREFIX)
        val portableName = name.replace('\\', '/')
        require(name.isNotEmpty()) { "Empty asset entry: $entryName" }
        require(!File(name).isAbsolute && !isPortableAbsolute(portableName)) {
            "Absolute asset entry: $entryName"
        }
        require(portableName.split('/').none { it == ".." }) {
            "Traversal asset entry: $entryName"
        }

        val canonicalRoot = assetDir.canonicalFile
        val destination = File(canonicalRoot, name).canonicalFile
        require(destination.path.startsWith(canonicalRoot.path + File.separator)) {
            "Asset destination escapes assets directory: $entryName"
        }
        return destination
    }

    /**
     * Returns the local destination for an archive asset ID without interpreting the ID as a
     * path. IDs remain unchanged in the imported rows; only their local filename is derived here.
     */
    fun destinationForId(assetDir: File, assetId: String): File {
        require(assetId.isNotBlank()) { "Empty asset ID" }
        require(assetId.none { it == '/' || it == '\\' }) { "Unsafe asset ID: $assetId" }
        require(assetId.none(Char::isISOControl)) { "Unsafe asset ID: $assetId" }
        return destination(assetDir, "assets/bundle-$assetId.bin")
    }

    private fun isPortableAbsolute(path: String): Boolean =
        path.startsWith('/') ||
            (path.length >= 3 && path[0].isLetter() && path[1] == ':' && path[2] == '/')
}
