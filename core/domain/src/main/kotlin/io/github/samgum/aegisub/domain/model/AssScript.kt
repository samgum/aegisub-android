package io.github.samgum.aegisub.domain.model

import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toPersistentList

/**
 * ASS 文件容器：不可变。支持 `[Script Info]`、`[Aegisub Project Garbage]`、`[V4+ Styles]`、
 * `[Fonts]` / `[Graphics]`、`[Events]` 以及 `[Aegisub Extradata]` 无损往返。
 *
 * @author 伤感咩吖
 */
data class AssScript(
    val info: ImmutableList<AssInfo> = persistentListOf(),
    val styles: ImmutableList<AssStyle> = persistentListOf(),
    val events: ImmutableList<AssEvent> = persistentListOf(),
    val attachments: ImmutableList<AssAttachment> = persistentListOf(),
    val properties: Map<String, String> = emptyMap(),
) {
    fun getScriptInfo(key: String): String? = info.firstOrNull { it.key == key }?.value

    fun withEvent(event: AssEvent): AssScript = copy(events = (events + event).toPersistentList())
    fun withEvents(newEvents: List<AssEvent>): AssScript = copy(events = newEvents.toPersistentList())
    fun withStyle(style: AssStyle): AssScript = copy(styles = (styles + style).toPersistentList())
    fun withStyles(newStyles: List<AssStyle>): AssScript = copy(styles = newStyles.toPersistentList())
    fun withInfo(newInfo: List<AssInfo>): AssScript = copy(info = newInfo.toPersistentList())
    fun withAttachments(newAttachments: List<AssAttachment>): AssScript = copy(attachments = newAttachments.toPersistentList())
    fun withProperties(newProperties: Map<String, String>): AssScript = copy(properties = newProperties.toMap())

    /** 添加内嵌字体或图像附件（自动净化文件名并在未指定分组时按扩展名推断）。 */
    fun attachFile(
        fileName: String,
        bytes: ByteArray,
        group: AttachmentGroup? = null,
    ): AssScript {
        val cleanName = AssAttachment.sanitizeFileName(fileName)
        val resolvedGroup = group ?: AssAttachment.inferGroupFromFileName(cleanName)
        val att = AssAttachment.fromBytes(cleanName, resolvedGroup, bytes)
        return copy(attachments = (attachments + att).toPersistentList())
    }

    /** 按下标批量移除附件。 */
    fun removeAttachments(indices: Set<Int>): AssScript {
        if (indices.isEmpty()) return this
        return copy(
            attachments = attachments.filterIndexed { idx, _ -> idx !in indices }.toPersistentList(),
        )
    }

    companion object {
        fun default(): AssScript = AssScript(
            info = persistentListOf(
                AssInfo("ScriptType", "v4.00+"),
                AssInfo("PlayResX", "384"),
                AssInfo("PlayResY", "288"),
            ),
            styles = persistentListOf(AssStyle()),
            events = persistentListOf(),
        )
    }
}
