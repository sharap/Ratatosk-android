import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

// Ступени доставки, которых в этой сборке не будет:
//
//     ./gradlew assembleRelease -Pratatosk.without=tor,nostr
//
// Список один на оба конца — и на признаки ядра, и на то, что видно
// в настройках. Разводить их нельзя: ядро без признака ступень поднять
// не может, но настройку сохраняет и честно отказывает, так что экран
// выглядел бы рабочим, а ступень молчала бы (FFI.md). Пока решение
// принимается здесь, такого расхождения не возникает.
val excludedTransports: Set<String> =
    (project.findProperty("ratatosk.without") as String?)
        ?.split(',')
        ?.map { it.trim().lowercase() }
        ?.filter { it.isNotEmpty() }
        ?.toSet()
        .orEmpty()

// Признак ядра на каждую ступень, которую можно убрать. Bluetooth здесь
// нет намеренно: признак `bt` включает радио BlueZ, то есть Linux, а на
// Android эфир даёт мост из приложения — убирается он не признаком,
// а тем, что радио ядру не вручают.
val transportFeatures = mapOf(
    "tor" to "tor",
    "mail" to "mail",
    "ygg" to "ygg-node",
    "nostr" to "nostr"
)
val removableTransports = transportFeatures.keys + "bt"

run {
    // Локальная сеть — опора лестницы §5.4 и единственная ступень, которой
    // не нужно ни адреса, ни настройки. Признака сборки у неё нет, и
    // приложение без неё осталось бы без ближнего круга вовсе.
    if ("lan" in excludedTransports) {
        throw GradleException("ratatosk.without: локальную сеть убрать нельзя — это опора §5.4")
    }
    val unknown = excludedTransports - removableTransports
    if (unknown.isNotEmpty()) {
        throw GradleException(
            "ratatosk.without: не знаю таких ступеней — ${unknown.sorted().joinToString(", ")}. " +
                "Убрать можно: ${removableTransports.sorted().joinToString(", ")}"
        )
    }
    if (excludedTransports.isNotEmpty()) {
        logger.lifecycle(
            "Ratatosk: сборка без ступеней — ${excludedTransports.sorted().joinToString(", ")}"
        )
    }
}

/** Признаки, с которыми собирается ядро: всё, что не убрали. */
val coreFeatures: List<String> =
    transportFeatures.filterKeys { it !in excludedTransports }.values.sorted()

// Ядро ждётся рядом с этим репозиторием: сборка берёт его рабочее дерево,
// а не пакет из реестра (README, «Сборка»).
val rustProjectDir = file("../../ratatosk-core")

// ABI, под которые собирается ядро, и цели rustup, которые им отвечают.
// Список один на оба конца — на саму сборку и на проверку целей ниже:
// разойдясь, они проверяли бы одно, а собирали другое.
val androidAbis = linkedMapOf(
    "x86_64" to "x86_64-linux-android",
    "arm64-v8a" to "aarch64-linux-android",
)

// Ряд версий ядра, под который собрано приложение.
//
// **Зачем привязка.** FFI — граница между двумя репозиториями, и ядро её
// меняет. Свежий пример: в `FfiReachability` прибавилось поле `waiting_notice`,
// и сборка встала на двух позиционных конструкторах. Это ещё удача —
// такое ловит компилятор. Не ловит он другого: новой ветки перечисления,
// которую `when` разберёт через `else`, и прежнего вызова с изменившимся
// смыслом. Собралось, встало на телефон и ведёт себя иначе. Привязка
// переводит «ядро ушло вперёд» из тихого расхождения в остановку сборки.
//
// **Почему две цифры, а не три.** До 1.0 ломающая единица — минор, так же
// считает и cargo: 0.5.0 и 0.5.1 совместимы, 0.5 и 0.6 — нет. Поэтому
// сверяется ряд `0.5`, а заплаты внутри ряда проходят молча.
//
// **Как поднимать.** Правкой этой строки, и прогоном проверок следом:
// соответствие FFI держат тесты приложения, а не эта сверка. Разово,
// не правя файл: `-Pratatosk.core.version=0.6`.
val coreVersionRequired = (project.findProperty("ratatosk.core.version") as String?) ?: "0.5"

/** Версия ядра — как её объявляет само ядро. */
val coreVersion: String = run {
    val manifest = rustProjectDir.resolve("Cargo.toml")
    if (!manifest.isFile) {
        throw GradleException(
            "Ядро не найдено — $manifest. Оно ждётся рядом с этим репозиторием (README, «Сборка»)."
        )
    }
    // Версия читается из `[workspace.package]`, а не первой подходящей
    // строкой: `version =` в этом файле есть ещё у каждой зависимости.
    val lines = manifest.readLines()
    val head = lines.indexOfFirst { it.trim() == "[workspace.package]" }
    if (head < 0) {
        throw GradleException("$manifest: нет раздела [workspace.package] — версию читать нечем")
    }
    lines.asSequence()
        .drop(head + 1)
        .takeWhile { !it.trimStart().startsWith("[") }
        .mapNotNull { Regex("""^\s*version\s*=\s*"([^"]+)"\s*$""").find(it)?.groupValues?.get(1) }
        .firstOrNull()
        ?: throw GradleException("$manifest: в разделе [workspace.package] нет версии")
}

run {
    fun series(version: String) = version.split('.').take(2).joinToString(".")
    val required = series(coreVersionRequired)
    if (series(coreVersion) != required) {
        throw GradleException(
            "Ядро рядом — $coreVersion, а сборка привязана к ряду $required. " +
                "Либо возьмите ядро этого ряда (`git -C ../ratatosk-core checkout v$required.0`), " +
                "либо поднимите привязку в app/build.gradle.kts и прогоните проверки: " +
                "./gradlew :app:testDebugUnitTest --rerun-tasks"
        )
    }
    logger.lifecycle("Ratatosk: ядро $coreVersion, привязка — ряд $required")
}

// Компилятор ядро называет само — точной версией в `rust-toolchain.toml`,
// — и cargo в его каталоге слушается этой строки, а не того, что стоит
// по умолчанию. Поднятая версия поэтому приезжает в эту сборку сама,
// а целей под Android у новой нет: 5 декабря ядро перешло на 1.97.1,
// и `assembleRelease` встал стеной «could not compile subtle», где про
// отсутствующую цель сказано одной строкой из сорока. Проверка переводит
// эту стену в одну строку с готовой командой.
//
// Цена — знание про устройство каталогов rustup. Поэтому «не нашли» здесь
// значит «молчим»: собирают и без rustup, и останавливать чужую сборку
// по своей догадке эта проверка не вправе.
run {
    val pinned = rustProjectDir.resolve("rust-toolchain.toml").takeIf { it.isFile } ?: return@run
    val channel = pinned.readLines()
        .firstNotNullOfOrNull {
            Regex("""^\s*channel\s*=\s*"([^"]+)"\s*$""").find(it)?.groupValues?.get(1)
        } ?: return@run
    val rustupHome = System.getenv("RUSTUP_HOME")?.let(::File)
        ?: File(System.getProperty("user.home"), ".rustup")
    val toolchain = rustupHome.resolve("toolchains")
        .listFiles { entry: File -> entry.isDirectory && entry.name.startsWith("$channel-") }
        ?.firstOrNull() ?: return@run
    val missing = androidAbis.values
        .filterNot { toolchain.resolve("lib/rustlib/$it").isDirectory }
    if (missing.isNotEmpty()) {
        throw GradleException(
            "Ядро собирается компилятором $channel (его rust-toolchain.toml), " +
                "а целей под Android у этого компилятора нет: ${missing.joinToString(", ")}. " +
                "Поставьте их: rustup target add ${missing.joinToString(" ")} --toolchain $channel"
        )
    }
}

// Ключ подписи описан в `keystore.properties` рядом с настройками проекта.
// В репозитории этого файла нет и быть не должно: в нём пароли. Образец —
// `keystore.properties.example`.
//
// Файла нет — release подписывается отладочным ключом, как и раньше: иначе
// собрать приложение не смог бы никто, кроме владельца ключа. Чем это
// плохо, сказано ниже у самой подписи.
val keystorePropertiesFile = rootProject.file("keystore.properties")
val hasReleaseKey = keystorePropertiesFile.exists()
val keystoreProperties = Properties().apply {
    if (hasReleaseKey) keystorePropertiesFile.inputStream().use { load(it) }
}

android {
    namespace = "chat.ratatosk.android"
    compileSdk = 37

    defaultConfig {
        applicationId = "chat.ratatosk.android"
        minSdk = 28
        targetSdk = 37
        // Код версии растёт с каждой выкладкой — иначе обновление не
        // встанет поверх установленного. Имя версии человеческое: до 1.0
        // приложению ещё идти.
        versionCode = 2
        versionName = "0.2.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        // Что из ступеней вошло в сборку — чтобы интерфейс не показывал
        // переключатель, за которым ничего нет.
        buildConfigField("boolean", "TRANSPORT_TOR", (!excludedTransports.contains("tor")).toString())
        buildConfigField("boolean", "TRANSPORT_MAIL", (!excludedTransports.contains("mail")).toString())
        buildConfigField("boolean", "TRANSPORT_YGG", (!excludedTransports.contains("ygg")).toString())
        buildConfigField("boolean", "TRANSPORT_NOSTR", (!excludedTransports.contains("nostr")).toString())
        buildConfigField("boolean", "TRANSPORT_BT", (!excludedTransports.contains("bt")).toString())
    }

    signingConfigs {
        // Конфигурация заводится, только когда есть чем её заполнить:
        // пустая `release`-подпись — это APK, который не поставится, а
        // узнаётся это в самом конце сборки.
        if (hasReleaseKey) {
            create("release") {
                // Недостающее поле — это остановка сборки, а не подстановка
                // умолчания. Пропущенный пароль иначе обернулся бы невнятным
                // отказом где-то в подписывальщике.
                fun required(name: String): String =
                    keystoreProperties.getProperty(name)?.takeIf { it.isNotBlank() }
                        ?: throw GradleException(
                            "keystore.properties: не задано `$name` " +
                                "(образец — keystore.properties.example)"
                        )

                val store = required("storeFile").let { raw ->
                    // `~` разворачивает оболочка, а не Java: без этого путь
                    // из привычной записи превращается в каталог с именем
                    // «~» внутри проекта.
                    val path = when {
                        raw == "~" -> System.getProperty("user.home")
                        raw.startsWith("~/") -> System.getProperty("user.home") + raw.substring(1)
                        else -> raw
                    }
                    val named = File(path)
                    // Относительный путь считаем от корня проекта, а не от
                    // текущего каталога: иначе сборка зависела бы от того,
                    // откуда её запустили.
                    if (named.isAbsolute) named else rootProject.file(path)
                }
                if (!store.isFile) {
                    throw GradleException("keystore.properties: хранилище не найдено — $store")
                }

                storeFile = store
                storePassword = required("storePassword")
                keyAlias = required("keyAlias")
                keyPassword = required("keyPassword")

                // Схема v3 доступна с Android 9, а ниже мы и не идём
                // (`minSdk 28`). Она умеет то, чего не умеет v2: сменить
                // ключ, не теряя обновляемость уже установленного. Ключ
                // мессенджера когда-нибудь придётся менять, и решать это
                // надо до первой раздачи, а не после.
                enableV2Signing = true
                enableV3Signing = true
            }
        }
    }

    buildTypes {
        release {
            // Без своего ключа release подписывается **отладочным**, и это
            // не мелочь, а прямое ограничение на раздачу:
            //
            //  * отладочный ключ общий для всех: пароль (`android`) и
            //    псевдоним (`androiddebugkey`) записаны в документации
            //    Android, так что подделать такую подпись может кто угодно.
            //    Для мессенджера, где подпись — единственное, чем система
            //    отличает обновление от подмены, это значит: раздавать
            //    такой APK нельзя;
            //  * в Google Play он не уйдёт — подписанное отладочным ключом
            //    там не принимают;
            //  * лежит он в `~/.android/debug.keystore`, то есть у каждого
            //    свой: собранное на одной машине не обновится поверх
            //    собранного на другой.
            signingConfig = if (hasReleaseKey) {
                signingConfigs.getByName("release")
            } else {
                logger.warn(
                    "Ratatosk: keystore.properties нет — release подписывается " +
                        "отладочным ключом. Такую сборку раздавать нельзя."
                )
                signingConfigs.getByName("debug")
            }
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }
    testOptions {
        unitTests {
            // Проверкам моделей нужен `android.util.Log`: без этого любой
            // вызов журнала в них падает «Method d in android.util.Log not
            // mocked». Ни одна проверка на журнал не смотрит.
            isReturnDefaultValues = true
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    buildFeatures {
        compose = true
        // Нужен, чтобы отличать отладочную сборку от готовой: журнал ядра
        // включается только в первой.
        buildConfig = true
    }

    splits {
        abi {
            isEnable = true
            reset()
            include("x86_64", "arm64-v8a")
            isUniversalApk = true
        }
    }

    sourceSets.getByName("main") {
        java.srcDir("src/main/java")
    }
}

dependencies {
    implementation("net.java.dev.jna:jna:5.19.1@aar")
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material3.adaptive)
    implementation(libs.androidx.compose.material3.adaptive.layout)
    implementation(libs.androidx.compose.material3.adaptive.navigation)
    implementation(libs.androidx.compose.material3.adaptive.navigation.suite)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.exifinterface)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.navigation.compose)
    implementation("androidx.documentfile:documentfile:1.0.1")
    implementation(libs.commonmark)
    implementation(libs.commonmark.autolink)
    implementation(libs.commonmark.strikethrough)
    implementation(libs.commonmark.tables)
    implementation(libs.coil.compose)
    implementation(libs.qr.code.generator)
    implementation(libs.mlkit.barcode.scanning)
    implementation(libs.androidx.camera.core)
    implementation(libs.androidx.camera.camera2)
    implementation(libs.androidx.camera.lifecycle)
    implementation(libs.androidx.camera.view)
    implementation(libs.androidx.camera.video)
    testImplementation(libs.junit)
    // Проверки моделей без ядра: `Dispatchers.setMain` и управляемое время.
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.9.0")
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
    debugImplementation(libs.androidx.compose.ui.tooling)
}

// Rust / UniFFI Integration
// Пустой `--features ""` cargo понимает иначе, чем отсутствие флага,
// поэтому при пустом наборе флага просто нет.
fun featureArgs(features: List<String>): List<String> =
    if (features.isEmpty()) emptyList() else listOf("--features", features.joinToString(" "))

val generatedDir = file("src/main/java")
val jniLibsDir = file("src/main/jniLibs")

val buildRustCore = tasks.register<Exec>("buildRustCore") {
    workingDir = rustProjectDir
    // For emulator (x86_64) and modern devices (arm64-v8a)
    // Набор признаков — часть входных данных задачи: собранное вчера
    // с другим набором переиспользовать нельзя, иначе уберёшь ступень,
    // а в `.so` останется прежняя.
    commandLine(
        listOf("cargo", "ndk") +
            androidAbis.keys.flatMap { listOf("-t", it) } +
            listOf(
                "-o", jniLibsDir.absolutePath,
                "build", "--profile", "release-android", "-p", "ratatosk-ffi", "--lib"
            ) + featureArgs(coreFeatures)
    )

    inputs.property("features", coreFeatures)
    inputs.dir(rustProjectDir.resolve("crates"))
    outputs.dir(jniLibsDir)
}

val buildRustHost = tasks.register<Exec>("buildRustHost") {
    workingDir = rustProjectDir
    commandLine(
        listOf("cargo", "build", "-p", "ratatosk-ffi", "--lib") + featureArgs(coreFeatures)
    )

    inputs.property("features", coreFeatures)
    inputs.dir(rustProjectDir.resolve("crates"))
    outputs.file(rustProjectDir.resolve("target/debug/libratatosk_ffi.so"))
}

tasks.register<Exec>("generateUniFFIBindings") {
    dependsOn(buildRustHost)
    workingDir = rustProjectDir

    val hostLibPath = rustProjectDir.resolve("target/debug/libratatosk_ffi.so")

    commandLine(
        "cargo", "run", "-p", "ratatosk-bindgen", "--bin", "uniffi-bindgen",
        "generate", "--library", hostLibPath.absolutePath,
        "--language", "kotlin", "--out-dir", generatedDir.absolutePath
    )

    // Набор признаков — вход и здесь, хотя сегодня поверхность FFI от него
    // не зависит (проверено: биндинги с `tor` и без него совпадают байт
    // в байт). Стоит одной функции уехать за признак, как Gradle отдал бы
    // привязки из кэша от другого набора — и расхождение вышло бы молча.
    inputs.property("features", coreFeatures)
    inputs.dir(rustProjectDir.resolve("crates/ffi"))
    outputs.dir(generatedDir)
}

// Радио Bluetooth — один файл на два репозитория.
//
// Заготовка живёт в ядре (`android/BtRadio.kt`), и это не вкусовщина:
// формат объявления, ротация слотов, кадрирование и выбор канала по классу
// — решения протокола, а они остаются ниже границы §13.3 одним экземпляром
// кода на оба радио. Платформе отданы только байты и числа.
//
// Копия здесь нужна среде разработки и чтению кода — как и привязки
// UniFFI, — поэтому сборка её перезаписывает, а не сверяет. Сверка
// оставляла бы человеку выбор «который из двух правильный», то есть
// ровно ту развилку, из которой и выходит расхождение: в ноябре копия
// отстала на правку про квоту обзора, и нашлось это руками, через `diff`.
//
// Цена названа прямо: **правка живёт в ядре**. Вышло лучше здесь — несите
// туда, иначе следующая сборка молча затрёт. Чтобы не затирала молча,
// задача говорит, когда файл менялся.
val syncBtRadio = tasks.register("syncBtRadio") {
    val source = rustProjectDir.resolve("android/BtRadio.kt")
    val target = file("src/main/java/org/ratatosk/bt/BtRadio.kt")
    inputs.file(source)
    outputs.file(target)
    doLast {
        val fresh = source.readText()
        if (!target.isFile || target.readText() != fresh) {
            target.writeText(fresh)
            logger.lifecycle("Ratatosk: BtRadio.kt взят из ядра — $source")
        }
    }
}

tasks.withType<org.jetbrains.kotlin.gradle.tasks.KotlinCompile>().configureEach {
    dependsOn("generateUniFFIBindings")
    dependsOn(syncBtRadio)
}

tasks.configureEach {
    if (name.contains("merge") && (name.contains("NativeLibs") || name.contains("JniLibFolders"))) {
        dependsOn(buildRustCore)
    }
}
