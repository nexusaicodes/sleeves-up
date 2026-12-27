package com.checkin.buildlogic

import org.gradle.api.DefaultTask
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.FileSystemOperations
import org.gradle.api.tasks.InputDirectory
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.work.DisableCachingByDefault
import javax.inject.Inject

/**
 * Spark's Compose Resources ship Nunito Sans a second time, as assets under
 * `composeResources/com.adevinta.spark.core/font/`, and assets are never shrunk. Nothing on Android
 * reads them: Spark draws its default family from `res/font` (discarded in `res/raw/keep.xml`), and the
 * app makes no `Res.*` read. So every variant's merged assets pass through this copy minus that
 * directory, as a transform of the ASSETS artifact rather than an edit of the merge task's output,
 * which keeps the merge cacheable and up to date.
 */
@DisableCachingByDefault(because = "A copy costs less than a cache round trip")
abstract class StripSparkFontAssets : DefaultTask() {
    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val mergedAssets: DirectoryProperty

    @get:OutputDirectory
    abstract val strippedAssets: DirectoryProperty

    @get:Inject
    abstract val files: FileSystemOperations

    @TaskAction
    fun strip() {
        files.sync {
            from(mergedAssets)
            into(strippedAssets)
            exclude("composeResources/com.adevinta.spark.core/font/**")
        }
    }
}
