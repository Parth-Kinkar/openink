import com.android.build.api.instrumentation.AsmClassVisitorFactory
import com.android.build.api.instrumentation.ClassContext
import com.android.build.api.instrumentation.ClassData
import com.android.build.api.instrumentation.FramesComputationMode
import com.android.build.api.instrumentation.InstrumentationParameters
import com.android.build.api.instrumentation.InstrumentationScope
import java.util.Properties
import org.objectweb.asm.ClassVisitor
import org.objectweb.asm.MethodVisitor
import org.objectweb.asm.Opcodes

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

// The release signing key lives outside git: keystore.properties (storeFile, storePassword,
// keyAlias, keyPassword). Without that file, release builds come out unsigned.
val keystore = Properties().apply {
    val file = rootProject.file("keystore.properties")
    if (file.exists()) file.inputStream().use { load(it) }
}

android {
    namespace = "io.github.parthkinkar.openink"
    compileSdk = 35

    defaultConfig {
        applicationId = "io.github.parthkinkar.openink"
        // Android 10+: needed for the front-buffer (low-latency) ink renderer.
        minSdk = 29
        targetSdk = 35
        versionCode = 69
        versionName = "2.29.1"
        // ARM only: the handwriting recognizer's native library is large, and Android tablets are ARM.
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
    }

    signingConfigs {
        if (!keystore.isEmpty) create("release") {
            storeFile = file(keystore.getProperty("storeFile"))
            storePassword = keystore.getProperty("storePassword")
            keyAlias = keystore.getProperty("keyAlias")
            keyPassword = keystore.getProperty("keyPassword")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release")
        }
        // The release build under another app ID and the debug key: installs beside the real
        // app, to check that code shrinking broke nothing. Drive sync can't connect in it.
        create("releaseTest") {
            initWith(getByName("release"))
            applicationIdSuffix = ".releasetest"
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += "release"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        compose = true
    }
}

kotlin {
    compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
}

/**
 * Adds missing closes to androidx.graphics (1.0.4, which Ink draws the live line with on Android 10 to 12);
 * why: canvas/LiveInkBuffers.kt. Stops the build if the library's code has changed: look whether a newer
 * version closes its buffers itself, then this can go.
 */
abstract class CloseLiveInkBuffers : AsmClassVisitorFactory<InstrumentationParameters.None> {
    private companion object {
        const val RENDERER = "androidx/graphics/CanvasBufferedRendererV29"
        const val REDRAWS = "$RENDERER\$RedrawBufferStrategy"
        const val KEEPS = "$RENDERER\$SingleBufferedStrategy"
        const val BUFFER = "Landroid/hardware/HardwareBuffer;"
        const val OURS = "io/github/parthkinkar/openink/canvas/LiveInkBuffers"
    }

    override fun isInstrumentable(classData: ClassData) = classData.className.replace('.', '/').let { it == RENDERER || it == REDRAWS }

    override fun createClassVisitor(classContext: ClassContext, nextClassVisitor: ClassVisitor): ClassVisitor {
        val redraws = classContext.currentClassData.className.endsWith("RedrawBufferStrategy")
        return object : ClassVisitor(Opcodes.ASM9, nextClassVisitor) {
            private var patched = 0

            override fun visitMethod(access: Int, name: String, descriptor: String, signature: String?, exceptions: Array<out String>?): MethodVisitor {
                val method = super.visitMethod(access, name, descriptor, signature, exceptions)
                if (name !in if (redraws) setOf("onRenderComplete", "restoreContents") else setOf("releaseBuffer")) return method
                return object : MethodVisitor(Opcodes.ASM9, method) {
                    // mHardwareBuffer = hardwareBuffer  ->  LiveInkBuffers.drawn(mHardwareBuffer, hardwareBuffer) before it
                    override fun visitFieldInsn(opcode: Int, owner: String, name: String, descriptor: String) {
                        if (redraws && opcode == Opcodes.PUTFIELD && name == "mHardwareBuffer") {
                            super.visitVarInsn(Opcodes.ALOAD, 0)
                            super.visitFieldInsn(Opcodes.GETFIELD, REDRAWS, name, BUFFER)
                            super.visitVarInsn(Opcodes.ALOAD, 1)
                            super.visitMethodInsn(Opcodes.INVOKESTATIC, OURS, "drawn", "($BUFFER$BUFFER)V", false)
                            patched++
                        }
                        super.visitFieldInsn(opcode, owner, name, descriptor)
                    }

                    // mAllocatedBuffers.remove(buffer)  ->  LiveInkBuffers.remove(mAllocatedBuffers, buffer, strategy is Single…)
                    // Bitmap.wrapHardwareBuffer(buffer, colors)  ->  LiveInkBuffers.wrap(buffer, colors, this)
                    override fun visitMethodInsn(opcode: Int, owner: String, name: String, descriptor: String, isInterface: Boolean) {
                        if (redraws && name == "wrapHardwareBuffer") {
                            super.visitVarInsn(Opcodes.ALOAD, 0)
                            super.visitMethodInsn(Opcodes.INVOKESTATIC, OURS, "wrap", descriptor.replace(")", "Ljava/lang/Object;)"), false)
                            patched++
                            return
                        }
                        if (redraws || owner != "java/util/HashMap" || name != "remove") return super.visitMethodInsn(opcode, owner, name, descriptor, isInterface)
                        super.visitVarInsn(Opcodes.ALOAD, 0)
                        super.visitFieldInsn(Opcodes.GETFIELD, RENDERER, "mPreservedRenderStrategy", "L$RENDERER\$PreservedRenderStrategy;")
                        super.visitTypeInsn(Opcodes.INSTANCEOF, KEEPS)
                        super.visitMethodInsn(Opcodes.INVOKESTATIC, OURS, "remove", "(Ljava/util/HashMap;Ljava/lang/Object;Z)Ljava/lang/Object;", false)
                        patched++
                    }

                    // One or two values more on the stack than before.
                    override fun visitMaxs(maxStack: Int, maxLocals: Int) = super.visitMaxs(maxStack + 2, maxLocals)
                }
            }

            override fun visitEnd() {
                check(patched == if (redraws) 2 else 1) { "androidx.graphics has changed: see CloseLiveInkBuffers in app/build.gradle.kts" }
                super.visitEnd()
            }
        }
    }
}

androidComponents.onVariants { variant ->
    variant.instrumentation.transformClassesWith(CloseLiveInkBuffers::class.java, InstrumentationScope.ALL) {}
    variant.instrumentation.setAsmFramesComputationMode(FramesComputationMode.COPY_FRAMES)
}

dependencies {
    // Plain JVM tests (./gradlew testReleaseTestUnitTest); org.json is Android's, so the tests bring their own.
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.play.services.auth)
    implementation(libs.androidx.work.runtime)
    implementation(libs.mlkit.digital.ink)
    implementation(libs.mlkit.text)
    implementation(libs.play.services.base)
    implementation(libs.litertlm)
    implementation(libs.anthropic.java)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.icons)
    debugImplementation(libs.androidx.compose.ui.tooling)

    implementation(libs.androidx.ink.authoring)
    implementation(libs.androidx.ink.brush)
    implementation(libs.androidx.ink.geometry)
    implementation(libs.androidx.ink.rendering)
    implementation(libs.androidx.ink.storage)
    implementation(libs.androidx.ink.strokes)
    implementation(libs.androidx.input.motionprediction)
}

// A unit test compares these two, so a change in either must run the tests again.
tasks.withType<Test>().configureEach { inputs.files("build.gradle.kts", "src/main/assets/changelog.txt") }
