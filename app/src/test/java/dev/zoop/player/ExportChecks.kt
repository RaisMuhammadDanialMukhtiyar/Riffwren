@file:JvmName("ExportChecks")
package dev.zoop.player

// Keep Java tests independent of Kotlin's variant-specific internal method names.
internal fun shotFormat(exports: Exports) = exports.shotFormat
internal fun shotName(exports: Exports, entry: Entry, at: Long) = exports.shotName(entry, at)
