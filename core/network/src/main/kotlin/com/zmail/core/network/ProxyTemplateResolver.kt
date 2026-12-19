package com.zmail.core.network

import com.zmail.core.model.ProxyConfig

/**
 * Resolves effective proxy URL through the 3-level group hierarchy and expands `{mail}` templates
 * matching the Resin sticky proxy convention (local-part stripped to lowercase alphanumeric).
 */
object ProxyTemplateResolver {
    fun resolveProxyUrl(
        email: String,
        accountProxyOverride: String?,
        groupChainUrls: List<String?>,
        globalDefaultProxy: String?
    ): ProxyConfig {
        val rawTemplate = sequenceOf(accountProxyOverride)
            .plus(groupChainUrls.asSequence())
            .plus(sequenceOf(globalDefaultProxy))
            .mapNotNull { it?.trim()?.takeIf(String::isNotEmpty) }
            .firstOrNull()
            ?: return ProxyConfig.DIRECT

        val expanded = expandMailPlaceholder(rawTemplate, email)
        return ProxyConfig.parse(expanded)
    }

    fun expandMailPlaceholder(template: String, email: String): String {
        if ("{mail}" !in template) return template
        val localPart = email.substringBefore('@')
            .lowercase()
            .replace(Regex("[^a-z0-9]"), "")
        return template.replace("{mail}", localPart)
    }
}
