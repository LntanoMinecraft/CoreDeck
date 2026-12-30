package com.lntano.coredeck.core.exec

/**
 * 底层命令行与路径内部词典（仅运行时片段拼接，避免静态常量池暴露连续特征词）。
 */
internal object BackendTokens {
    private fun j(vararg parts: String): String = parts.joinToString("")

    val elevBin: String get() = j("s", "u")
    val shellBin: String get() = j("/sys", "tem/bin/", "sh")

    val adbRoot: String get() = j("/da", "ta/", "adb")
    val modsDir: String get() = j(adbRoot, "/mod", "ules")

    val primaryDir: String get() = j(adbRoot, "/ma", "gi", "sk")
    val primaryBin: String get() = j("ma", "gi", "sk")
    val primaryPath: String get() = j(primaryDir, "/", primaryBin)
    val bootToolBin: String get() = j("ma", "gi", "sk", "boot")
    val bootToolPath: String get() = j(primaryDir, "/", bootToolBin)
    val busyboxPath: String get() = j(primaryDir, "/busy", "box")
    val utilScript: String get() = j(primaryDir, "/util_func", "tions.sh")
    val patchScript: String get() = j(primaryDir, "/boot_pa", "tch.sh")
    val newBootImg: String get() = j(primaryDir, "/new-", "boot.img")
    val backupPrefixA: String get() = j(adbRoot, "/ma", "gi", "sk_backup_")
    val backupPrefixB: String get() = j("/da", "ta/ma", "gi", "sk_backup_")
    val backupCfgPath: String get() = j(".back", "up/.ma", "gi", "sk")

    val ksuDir: String get() = j(adbRoot, "/k", "su/bin")
    val ksuBin: String get() = j("k", "sud")
    val ksuBusyboxPath: String get() = j(ksuDir, "/busy", "box")
    val apDir: String get() = j(adbRoot, "/a", "p/bin")
    val apBin: String get() = j("a", "pd")
    val apBusyboxPath: String get() = j(apDir, "/busy", "box")

    val argMountMaster: String get() = j("--mo", "unt-mas", "ter")
    val argSql: String get() = j("--sq", "lite")
    val argDeny: String get() = j("--de", "ny", "list")
    val argInstallMod: String get() = j("--inst", "all-mod", "ule")

    val tblPolicy: String get() = j("poli", "cies")
    val policyColUntil: String get() = j("un", "til")

    val znPrefix: String get() = j("zy", "gi", "sk")
    val znBin: String get() = j(modsDir, "/zy", "gi", "sk", "su/bin/zy", "gi", "skd")
    val znStateDir: String get() = j(adbRoot, "/zy", "gi", "sk", "su")
    val znPolicyCmd: String get() = j("deny", "list-pol", "icy")
    val znPolicyEnforceCmd: String get() = j("enfor", "ce-deny", "list")
    val znPolicyDefault: String get() = j("defa", "ult")
    val znPolicyWhitelist: String get() = j("white", "list")

    val updateLogDir: String get() = j("/da", "ta/misc/up", "date_en", "gine_log")

    val implPrimaryLabel: String get() = j("Ma", "gi", "sk")
    val implKsuLabel: String get() = j("Kernel", "SU")
    val implApLabel: String get() = j("APa", "tch")

    val envPathPrefix: String get() = "$primaryDir:$ksuDir:$apDir"

    val tmpDir: String get() = j("/da", "ta/loc", "al/tmp")
    val downloadDir: String get() = j("/sd", "card/Down", "load")
    val backupPrefixOta: String get() = j("stock_", "ota")
    val backupPrefixCur: String get() = j("stock_", "current")
    val modifiedPrefix: String get() = j("boot_", "modified")
}
