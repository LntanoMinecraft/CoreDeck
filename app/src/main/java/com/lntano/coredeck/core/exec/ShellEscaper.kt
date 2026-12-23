package com.lntano.coredeck.core.exec

/**
 * Shell 参数转义与强类型输入校验器。
 */
object ShellEscaper {
    private val pkgRegex = Regex("^[a-zA-Z][a-zA-Z0-9_]*(\\.[a-zA-Z0-9_]+)+$")
    private val procRegex = Regex("^[a-zA-Z][a-zA-Z0-9_]*(\\.[a-zA-Z0-9_]+)+(:[a-zA-Z0-9_.-]+)?$")
    private val modIdRegex = Regex("^[a-zA-Z0-9._-]+$")

    private val protectedExact = setOf(
        "", "/", "/data", "/sdcard", "/storage", "/storage/emulated", "/storage/emulated/0"
    )

    private val protectedPrefixes = listOf(
        "/sdcard/DCIM", "/sdcard/Download", "/sdcard/Documents", "/sdcard/Pictures",
        "/sdcard/Music", "/sdcard/Movies", "/sdcard/Podcasts", "/sdcard/Ringtones",
        "/sdcard/Alarms", "/sdcard/Notifications",
        "/storage/emulated/0/DCIM", "/storage/emulated/0/Download",
        "/storage/emulated/0/Documents", "/storage/emulated/0/Pictures",
        "/storage/emulated/0/Music", "/storage/emulated/0/Movies",
        "/storage/emulated/0/Podcasts", "/storage/emulated/0/Ringtones",
        "/storage/emulated/0/Alarms", "/storage/emulated/0/Notifications",
        "/sdcard/Android/obb", "/sdcard/Android/media",
        "/storage/emulated/0/Android/obb", "/storage/emulated/0/Android/media"
    )

    private val protectedSegments = listOf(
        "/files", "/databases", "/shared_prefs", "/no_backup", "/lib", "/code_cache"
    )

    /** POSIX 单引号安全转义 */
    fun quote(raw: String): String {
        return "'" + raw.replace("'", "'\"'\"'") + "'"
    }

    /** 校验非负纯数字 UID（防 SQL 注入） */
    fun requireValidUid(uid: Int): Int {
        require(uid >= 0) { "非法 UID: $uid" }
        return uid
    }

    /** 校验合法 Android 包名 */
    fun requireValidPackageName(pkg: String): String {
        require(pkgRegex.matches(pkg)) { "非法包名: $pkg" }
        return pkg
    }

    /** 校验合法进程名（支持包名或 包名:子进程） */
    fun requireValidProcessName(proc: String): String {
        require(procRegex.matches(proc)) { "非法进程名: $proc" }
        return proc
    }

    /** 校验合法模块目录 ID，禁止路径穿越与控制字符 */
    fun requireValidModuleId(id: String): String {
        require(id.isNotBlank() && id != "." && id != ".." && modIdRegex.matches(id)) {
            "非法模块 ID: $id"
        }
        return id
    }

    /** 严格对齐受保护路径黑名单 */
    fun isProtectedPath(rawPath: String): Boolean {
        val normalized = if (rawPath.length > 1) rawPath.trimEnd('/') else rawPath
        if (normalized in protectedExact) return true
        if (normalized.contains("/../") || normalized.endsWith("/..")) return true

        for (prefix in protectedPrefixes) {
            if (normalized == prefix || normalized.startsWith("$prefix/")) return true
        }
        for (seg in protectedSegments) {
            if (normalized.endsWith(seg) || normalized.contains("$seg/")) return true
        }
        if (normalized.split('/').any { it.startsWith("app_") }) return true
        return false
    }

    /** 校验允许清理的应用 cache 目录（非受保护且必须以 /cache 结尾） */
    fun requireSafeCacheDir(path: String): String {
        val normalized = path.trimEnd('/')
        require(!isProtectedPath(normalized)) { "拒绝访问受保护路径: $path" }
        require(normalized.endsWith("/cache")) { "非合法缓存目录: $path" }
        return normalized
    }

    /** 格式化底层绝对路径的 FUSE -> 底层存储映射（供 lsattr 读取真实 inode） */
    fun toPhysicalPath(path: String): String {
        return when {
            path.startsWith("/sdcard/") -> "/data/media/0/" + path.removePrefix("/sdcard/")
            path.startsWith("/storage/emulated/0/") -> "/data/media/0/" + path.removePrefix("/storage/emulated/0/")
            else -> path
        }
    }
}
