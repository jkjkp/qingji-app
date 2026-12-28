package cn.jkp.qingji.reminder

internal enum class DeviceBrand(val label: String, vararg val aliases: String) {
    XIAOMI("小米 / Redmi", "xiaomi", "redmi", "poco"),
    HUAWEI("华为", "huawei"),
    HONOR("荣耀", "honor"),
    OPPO("OPPO / 一加", "oppo", "oneplus"),
    VIVO("vivo / iQOO", "vivo", "iqoo"),
    REALME("realme", "realme"),
    OTHER("通用 Android");

    companion object {
        fun detect(brand: String, manufacturer: String): DeviceBrand =
            listOf(brand, manufacturer).firstNotNullOfOrNull { value ->
                entries.find { value.trim().lowercase() in it.aliases }
            } ?: OTHER
    }
}
