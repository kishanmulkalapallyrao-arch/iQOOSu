import com.v7878.zygisk.gradle.ZygoteLoader
import org.jetbrains.kotlin.gradle.tasks.KotlinCompile
import java.security.MessageDigest
import java.io.PrintStream
import java.util.Locale
import kotlin.io.path.Path

plugins {
    alias(libs.plugins.agp.app)
    alias(libs.plugins.kotlin)
    alias(libs.plugins.com.github.aerathstuff.zygoteloader)
}

val appPackageName: String by rootProject.extra

android {
    namespace = "$appPackageName.zygote"

    defaultConfig {
        applicationId = namespace
    }

    sourceSets {
        getByName("main") {
            java {
                srcDirs(Path(rootDir.path, "external", "AndroidVMTools", "src", "main", "java"))
            }
        }
    }
}

tasks.clean {
    for (item in arrayOf("debug", "release")) {
        delete(File(android.sourceSets[item].assets.srcDirs.first(), "manager.apk"))
    }
}

afterEvaluate {
    android.applicationVariants.forEach { variant ->
        val variantCapped = variant.name.replaceFirstChar { it.titlecase(Locale.ROOT) }
        val variantLowered = variant.name.lowercase(Locale.ROOT)

        val outSrcDir = layout.buildDirectory.dir("generated/source/signInfo/${variantLowered}")
        val outSrc = outSrcDir.get().file("org/frknkrc44/hma_oss/zygote/Magic.java")
        val signInfoTask = tasks.register("generate${variantCapped}SignInfo") {
            description = "Generate signature info for verification"

            inputs.files(rootProject.file("iqoosu/manager.apk"), rootProject.file("iqoosu/manager-cert.der"))
            outputs.file(outSrc)
            outputs.file(File(android.sourceSets[variantLowered].assets.srcDirs.first(), "manager.apk"))
            doLast {
                addManagerApp(variantLowered)

                outSrc.asFile.parentFile.mkdirs()
                val bytes = rootProject.file("iqoosu/manager-cert.der").readBytes()
                val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
                    .joinToString("") { "%02x".format(it) }
                check(digest == "35caf9c5e4859a36a75a0645b5e8faf16adbdc48e28ae393671e6b859edf3d43")
                PrintStream(outSrc.asFile).use { stream ->
                    stream.println("package org.frknkrc44.hma_oss.zygote;")
                    stream.println("public final class Magic {")
                    stream.print("public static final byte[] magicNumbers = {")
                    stream.print(bytes.joinToString(",") { it.toString() })
                    stream.println("};")
                    stream.println("}")
                }
            }
        }
        variant.registerJavaGeneratingTask(signInfoTask, outSrcDir.get().asFile)
        tasks.named("merge${variantCapped}Assets").configure { dependsOn(signInfoTask) }

        val kotlinCompileTask = tasks.findByName("compile${variantCapped}Kotlin") as KotlinCompile
        kotlinCompileTask.dependsOn(signInfoTask)
        val srcSet = objects.sourceDirectorySet("magic", "magic").srcDir(outSrcDir)
        kotlinCompileTask.source(srcSet)
    }
}

fun addManagerApp(variant: String) {
    val builtFile = rootProject.file("iqoosu/manager.apk")

    if (!builtFile.exists()) {
        throw GradleException("The manager app for $variant ($builtFile) is not built yet")
    }

    builtFile.copyTo(
        File(android.sourceSets[variant].assets.srcDirs.first(), "manager.apk"),
        overwrite = true,
    )
}

zygisk {
    // inject to system_server
    packages(ZygoteLoader.PACKAGE_SYSTEM_SERVER)

    // module properties
    id = "hma_oss_zygisk"
    name = "HMA-OSS Zygisk"
    author = "frknkrc44"
    description = "A Zygisk backend for HMA-OSS"
    entrypoint = "org.frknkrc44.hma_oss.zygote.ZygoteEntry"
    archiveName = "${rootProject.name}-ZYGISK-${android.defaultConfig.versionName}"
    updateJson = "https://furkank.net/hma_oss_update_checker.json"
    isAddVariantToArchiveName = true
}

dependencies {
    implementation(projects.common)
    compileOnly(projects.stub)

    implementation(libs.androidx.annotation.jvm)
    implementation(libs.io.github.vova7878.r8annotations)
    implementation(libs.dev.rikka.hidden.compat)

    api(androidvmtools.panama.core)
    api(androidvmtools.panama.unsafe)
    api(androidvmtools.panama.llvm)

    implementation(androidvmtools.sun.cleaner)
}
