import java.io.StringReader
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory
import org.xml.sax.InputSource
import org.xml.sax.SAXException

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.ksp)
    alias(libs.plugins.room)
}

android {
    namespace = "com.takto.app"
    compileSdk {
        version = release(36) {
            minorApiLevel = 1
        }
    }

    defaultConfig {
        applicationId = "com.takto.app"
        minSdk = 24
        //noinspection OldTargetApi
        targetSdk = 36
        versionCode = 1
        versionName = "1.0.0-beta"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    buildFeatures {
        buildConfig = true
        viewBinding = true
    }

    buildTypes {
        create("instrumentation") {
            initWith(getByName("debug"))
            applicationIdSuffix = ".instrumentation"
            matchingFallbacks += "debug"
        }
        release {
            optimization {
                enable = false
            }
        }
    }
    testBuildType = "instrumentation"
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
}

room {
    schemaDirectory("$projectDir/schemas")
}

abstract class ValidateSourceXml : DefaultTask() {
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val sourceXml: ConfigurableFileCollection

    @TaskAction
    fun validate() {
        val parser = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
            setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "")
            setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "")
        }.newDocumentBuilder()
        val decoder = Charsets.UTF_8.newDecoder()

        sourceXml.files.sortedBy { it.path }.forEach { file ->
            val xml = try {
                decoder.decode(ByteBuffer.wrap(file.readBytes())).toString()
            } catch (error: CharacterCodingException) {
                throw GradleException("${file.path} must be encoded as UTF-8.", error)
            }
            if (xml.startsWith('\uFEFF')) {
                throw GradleException("${file.path} contains a UTF-8 BOM. Save it as UTF-8 without BOM.")
            }
            try {
                parser.parse(InputSource(StringReader(xml)))
            } catch (error: SAXException) {
                throw GradleException("${file.path} contains malformed XML. ${error.message}", error)
            }
        }
    }
}

val validateSourceXml by tasks.registering(ValidateSourceXml::class) {
    group = "verification"
    description = "Checks that Android source XML is well-formed UTF-8 without a BOM."
    sourceXml.from(fileTree("src") {
        include("**/res/**/*.xml", "**/AndroidManifest.xml")
    })
}

tasks.matching { it.name == "preBuild" }.configureEach {
    dependsOn(validateSourceXml)
}

dependencies {
    implementation(libs.androidx.room.runtime)
    ksp(libs.androidx.room.compiler)
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.media3.exoplayer)
    implementation(libs.androidx.media3.session)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.ktx)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.material)
    testImplementation(libs.junit)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
}
