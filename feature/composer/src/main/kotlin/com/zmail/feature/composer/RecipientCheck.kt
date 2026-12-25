package com.zmail.feature.composer

internal data class RecipientCheck(
    val to: List<String> = emptyList(),
    val cc: List<String> = emptyList(),
    val error: String? = null
) {
    companion object {
        private val localPart = Regex("""[^\s@<>()\[\]:;,\\"]+""")
        private val domainLabel = Regex("""[\p{L}\p{N}](?:[\p{L}\p{N}-]{0,61}[\p{L}\p{N}])?""")

        private fun valid(address: String): Boolean {
            val user = address.substringBefore('@')
            val host = address.substringAfter('@', "")
            return address.none { it.isISOControl() || it.isWhitespace() } &&
                localPart.matches(user) && !user.startsWith('.') && !user.endsWith('.') &&
                ".." !in user && host.length <= 253 && host.split('.').all(domainLabel::matches)
        }

        fun parse(toInput: String, ccInput: String): RecipientCheck {
            val seen = mutableSetOf<String>()
            val to = mutableListOf<String>()
            val cc = mutableListOf<String>()
            for ((input, output) in listOf(toInput to to, ccInput to cc)) {
                val label = if (output === to) "收件人" else "抄送"
                val entries = input.split(',', ';', '，', '；', '\n').map { it.trim() }.filter { it.isNotEmpty() }
                for ((index, address) in entries.withIndex()) {
                    if (!valid(address)) return RecipientCheck(
                        error = "$label 第 ${index + 1} 个地址格式有误：${address.take(48)}"
                    )
                    // Keep the local part intact for case-sensitive mail servers.
                    val key = address.substringBefore('@') + "@" + address.substringAfter('@').lowercase()
                    if (seen.add(key)) output.add(address)
                }
            }
            return if (seen.isEmpty()) RecipientCheck(error = "请填写至少一个收件人邮箱")
            else RecipientCheck(to, cc)
        }
    }
}
