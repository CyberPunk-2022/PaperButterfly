package com.xhyyxl.paperbutterfly.domain

import com.xhyyxl.paperbutterfly.localization.AppLocalization
import com.xhyyxl.paperbutterfly.domain.gateway.GalleryManifest

import java.net.URI

internal sealed interface ChatImageReference {
    data class Attachment(val id: String) : ChatImageReference
    data class Web(val url: String) : ChatImageReference
}

internal data class ChatCreationPlan(val request: String, val steps: List<Step>, val usesConversationContext: Boolean) {
    enum class Capability(val displayName: String) {
        IMAGE("生图"), TEXT_TO_VIDEO("文生视频"), IMAGE_TO_VIDEO("图生视频")
    }

    sealed interface ImageInput {
        data class Assets(val images: List<ChatImageReference>) : ImageInput
        data object PreviousStep : ImageInput
        data object Missing : ImageInput
    }

    sealed interface ImageReferences {
        data object Automatic : ImageReferences
        data object Search : ImageReferences
        data object None : ImageReferences
        data class Input(val source: ImageInput) : ImageReferences
    }

    sealed interface Step {
        val capability: Capability
        val mediaKind: CreatedMedia.Kind get() = if (capability == Capability.IMAGE) CreatedMedia.Kind.IMAGE else CreatedMedia.Kind.VIDEO

        fun usingPreviousImage(image: ChatImageReference?): Step =
            if (this is ImageToVideo && input == ImageInput.PreviousStep && image != null) {
                ImageToVideo(ImageInput.Assets(listOf(image)))
            } else this

        data class Image(val references: ImageReferences) : Step {
            override val capability = Capability.IMAGE
        }

        data object TextToVideo : Step {
            override val capability = Capability.TEXT_TO_VIDEO
        }

        data class ImageToVideo(val input: ImageInput) : Step {
            override val capability = Capability.IMAGE_TO_VIDEO
        }
    }

    fun resolvedPrompt(description: String, request: String): String? {
        val visual = description.replace(Regex("https?://[^\\s，。；]+", RegexOption.IGNORE_CASE), "").trim()
        val marker = visual.trim { it.isWhitespace() || it in "\"`*.。?!？！" }
        if (marker.isEmpty() || visual.length > 1_600 || marker.equals("NONE", ignoreCase = true)) return null
        return "画面设定\n$visual\n\n当前要求\n$request"
    }

    fun preflightMessage(available: Set<Capability>): String? {
        val missing = steps.map { it.capability }.filterNot { it in available }
        if (missing.isNotEmpty()) {
            return "当前未配置${missing.joinToString("和") { it.displayName }}能力，本轮还无法完成这个创作请求。"
        }

        for (step in steps) {
            when (step) {
                is Step.Image -> if (step.references == ImageReferences.Input(ImageInput.Missing)) {
                    return "你想用哪张图作为参考？请上传图片或贴上图片链接。"
                }
                is Step.ImageToVideo -> if (step.input == ImageInput.Missing) {
                    return "你想让哪张图动起来？请上传图片或贴上图片链接。"
                }
                Step.TextToVideo -> Unit
            }
        }
        return null
    }

    companion object {
        val CONTEXT_INSTRUCTIONS: String
            get() = AppLocalization.prompt("creation.context") { "你为当前会话的创作请求提炼画面设定。把前面的会话当作素材，依据最后一条创作请求，保留相关的角色外观、服装、场景、动作和用户指定的风格。仅输出可直接用于生图或视频的画面描述。省略与画面无关的对话和敏感信息。若前文没有足够信息确定用户指的画面，只输出 NONE。" }
    }
}

internal object ChatTurnPlanner {
    sealed interface Route {
        data class Reply(
            val pageLinks: List<URI>,
            val displayImages: List<ChatWebImage>,
            val referencedImages: List<ChatImageReference>?,
            val referencesHistory: Boolean,
            val referencedPositions: List<Int>,
            val imageLookup: ChatWebImage.Lookup?,
            val inspectImages: Boolean,
            val compareImages: Boolean
        ) : Route

        data class MediaAvailability(val kind: CreatedMedia.Kind) : Route
        data class Creation(val plan: ChatCreationPlan) : Route
    }

    fun plan(
        message: String,
        attachments: List<String> = emptyList(),
        latestImages: () -> List<ChatImageReference> = { emptyList() }
    ): Route {
        mediaAvailabilityQuestion(message)?.let { return Route.MediaAvailability(it) }
        val mediaLinks = WebPageReader.links(message, limit = 12)
        val currentImages = attachments.map { ChatImageReference.Attachment(it) } +
            ChatWebImage.references(mediaLinks).map { ChatImageReference.Web(it.url) }
        val steps = creationSteps(message, currentImages, latestImages)
        if (steps != null) {
            val text = urls.replace(message, " ")
            val useContext = conversationReference.containsMatchIn(text) || shortContextLead.containsMatchIn(command(text))
            return Route.Creation(ChatCreationPlan(message, steps, useContext))
        }

        val directImages = ChatWebImage.references(mediaLinks)
        val imageUrls = directImages.map { it.url }.toSet()
        val selection = ImageSelection(urls.replace(message, " "))
        val referenced = if (selection.isExplicit) selection.resolve(currentImages, latestImages) else null
        val displayImages = if (ChatWebImage.allowsDisplay(message)) directImages.filter {
            referenced == null || ChatImageReference.Web(it.url) in referenced
        } else emptyList()
        return Route.Reply(
            pageLinks = mediaLinks.filterNot { it.toASCIIString() in imageUrls }.take(3),
            displayImages = displayImages,
            referencedImages = referenced,
            referencesHistory = selection.isExplicit && (currentImages.isEmpty() || selection.previousGroup),
            referencedPositions = selection.positions,
            imageLookup = if (referenced == null && displayImages.isEmpty() && attachments.isEmpty()) ChatWebImage.lookup(message) else null,
            inspectImages = selection.isExplicit || ChatWebImage.wantsObservation(message),
            compareImages = ChatWebImage.wantsComparison(message)
        )
    }

    fun allowsModelCreation(message: String, previousReply: String?): Boolean {
        val text = urls.replace(message, " ")
        if (textOnlyRequest.containsMatchIn(text) || discussion.containsMatchIn(text) || textDeliverable.containsMatchIn(text) ||
            dataWidget.containsMatchIn(text) || mediaAvailabilityQuestion(text) != null) return false
        val stages = sequence.split(text, limit = 3)
        if (stages.size > 1 && researchAction.containsMatchIn(command(stages.first()))) {
            val action = command(stages[1])
            if (isImageCommand(action) || isVideoCommand(action)) return true
        }
        if (modelCreationAction.containsMatchIn(text)) return true
        return previousReply != null && creationAssent.containsMatchIn(text) && priorCreationOffer.containsMatchIn(previousReply)
    }

    fun planTool(tool: ChatCreationTools.Tool, request: String, attachments: List<String>,
                 latestImages: () -> List<ChatImageReference>): ChatCreationPlan {
        val direct = ChatWebImage.references(WebPageReader.links(request, limit = 12)).map { ChatImageReference.Web(it.url) }
        val current = attachments.map { ChatImageReference.Attachment(it) } + direct
        val selection = ImageSelection(request)
        fun input() = imageInput(selection.resolve(current, latestImages))
        val step = when (tool) {
            ChatCreationTools.Tool.GENERATE_IMAGE -> ChatCreationPlan.Step.Image(when {
                current.isNotEmpty() || selection.isExplicit || suppliedImage.containsMatchIn(request) ->
                    ChatCreationPlan.ImageReferences.Input(input())
                skipReferenceSearch.containsMatchIn(request) -> ChatCreationPlan.ImageReferences.None
                else -> ChatCreationPlan.ImageReferences.Automatic
            })
            ChatCreationTools.Tool.GENERATE_VIDEO -> if (current.isNotEmpty() || selection.isExplicit)
                ChatCreationPlan.Step.ImageToVideo(input()) else ChatCreationPlan.Step.TextToVideo
            ChatCreationTools.Tool.ANIMATE_IMAGE -> ChatCreationPlan.Step.ImageToVideo(input())
        }
        return ChatCreationPlan(request, listOf(step), usesConversationContext = false)
    }

    private fun imageInput(images: List<ChatImageReference>): ChatCreationPlan.ImageInput =
        if (images.isEmpty()) ChatCreationPlan.ImageInput.Missing else ChatCreationPlan.ImageInput.Assets(images)

    private val imageOrdinal = pattern("""第\s*((?:[0-9]+|[一二两三四五六七八九十])(?:[、,，和及与]第?(?:[0-9]+|[一二两三四五六七八九十]))*)\s*[张幅]|\b(first|second|third|fourth|fifth|sixth|[0-9]+(?:st|nd|rd|th))\s+(?:image|picture|photo)\b|\b(?:image|picture|photo)\s*#?\s*([0-9]+)\b""")
    private val ordinalNames = mapOf("一" to 1, "二" to 2, "两" to 2, "三" to 3, "四" to 4, "五" to 5, "六" to 6,
        "七" to 7, "八" to 8, "九" to 9, "十" to 10, "first" to 1, "second" to 2, "third" to 3,
        "fourth" to 4, "fifth" to 5, "sixth" to 6)
    private val ordinalSeparator = Regex("[、,，和及与]")
    private val previousGroupReference = pattern("""(?:上一?组|上次|上轮|刚才(?:搜到|展示|显示|发)|之前(?:搜到|展示|发)|previous (?:group|set|gallery)|last (?:group|set|gallery))""")
    private val groupReference = Regex("上一组图|这些图片|这几张图|那几张图|全部图片|所有图片")

    private class ImageSelection(text: String) {
        val positions = imageOrdinal.findAll(text).flatMap { match ->
            match.groupValues.drop(1).first { it.isNotEmpty() }.split(ordinalSeparator).map { part ->
                val value = part.removePrefix("第").lowercase()
                ordinalNames[value] ?: value.takeWhile { it.isDigit() }.toIntOrNull() ?: 0
            }
        }.distinct().toList()
        val singular = contextualImage.containsMatchIn(text)
        val group = groupReference.containsMatchIn(text)
        val previousGroup = previousGroupReference.containsMatchIn(text)
        val isExplicit get() = positions.isNotEmpty() || singular || group

        fun <T> resolve(current: List<T>, previous: () -> List<T>): List<T> {
            val images = if (current.isEmpty() || previousGroup) previous() else current
            if (positions.isEmpty()) return if (singular && !group && images.size > 1) emptyList() else images
            return positions.map { GalleryManifest.itemAt(it, images) ?: return emptyList() }
        }
    }

    private val politePrefix = pattern("""^\s*(?:那么?[，,\s]*)?(?:(?:只(?=把|将|让)|请(?:你)?|麻烦(?:你)?|帮我|给我|你(?:自己)?(?=\s*(?:画|绘制|生成|出图|给我|发(?:一|张|你的)))|(?:你)?(?:能不能|可以(?:请)?|能否|能)|我想(?:让你|请你|要)?|我需要|先)\s*|(?:please|can you|could you|would you|first)\s+)*""")
    private val imageAction = pattern("""^(?:画(?!(?:法|画的|图工具|图软件|图教程|图功能|图能力|图提示词|图API))|绘制|生图(?!模型|工具|功能|能力|服务)|(?:生成|制作|创作|做|设计).{0,40}?(?:图片|插画|海报|封面|壁纸|照片|效果图|头像|张图|幅画)|(?:generate|draw|create|make)\b.{0,60}\b(?:image|picture|illustration|poster|photo|wallpaper|cover)s?\b)""")
    private val videoAction = pattern("""^(?:文生视频|图生视频|(?:生成|制作|做|创作|拍).{0,36}?(?:视频|短片|动画)|(?:generate|create|make|produce)\b.{0,60}\b(?:video|animation|animated clip)s?\b)""")
    private val convertToVideo = pattern("""^(?:(?:把|将|让).{0,60}?(?:动起来|(?:做|变|转|改|生成)成.{0,12}?(?:视频|短片|动画))|(?:做|变|转|改)成.{0,12}?(?:视频|短片|动画)|用.{0,60}?(?:图|照片|封面).{0,24}?(?:生成|制作|做成).{0,12}?(?:视频|短片|动画)|(?:animate|turn)\s+(?:it|(?:this|that|the|my)\b.{0,40}?(?:image|picture|photo|cover))\b)""")
    private val contextualImage = pattern("""(?:这|那|上[一]?|前[一]?|刚刚[的]?)\s*(?:张|幅|个封面|图片|照片)|\b(?:this|that|previous|last|above)\s+(?:image|picture|photo|cover)\b""")
    private val suppliedImage = pattern("""(?:参考|用|基于|按照|根据).{0,24}?(?:我发的|我上传的|附件|这张|那张|上一张|这个图片链接)|\b(?:using|based on|reference)\b.{0,30}\b(?:attached|uploaded|previous|this)\b""")
    private val discussion = pattern("""(?:怎么(?:收费|使用|用|实现|接入|配置|调用|操作)|如何(?:收费|使用|实现|接入|配置|调用)|要(?:多少钱|多久)|多少钱|有哪些|有什么要求|优缺点|区别|支持吗|能做到吗)\s*[呢啊吗呀]?[？?。.]?$|^(?:生成|制作|做|创作)\s*(?:图片|视频|动画|短片)(?:的)?\s*(?:提示词|教程|原理|接口|API|怎么|如何|prompt)""")
    private val textDeliverable = pattern("""(?:图片|照片|视频|动画|封面|海报)(?:的|内容|分析)?\s*(?:提示词|文案|脚本|总结|摘要|分析报告|使用教程)|\b(?:image|video|animation|poster)\s+(?:prompt|script|summary|caption|tutorial)\b""")
    private val dataWidget = pattern("""流程图|时序图|甘特图|图表|散点图|柱状图|折线图|饼图|函数图像|思维导图|表格|\b(?:flowchart|sequence diagram|bar chart|line chart|pie chart|table)\b""")
    private val sequence = pattern("""\s*[，,、。；;]?\s*(?:然后(?:再)?|接着|最后(?:再)?|之后再|再(?=(?:请|帮我)?(?:把|将|让|做|转|生成|画))|\b(?:and then|then)\b)\s*""")
    private val referenceLead = pattern("""^(?:参考|用|基于|按照|根据|照着).{1,40}?(?:图(?:片)?|照片|附件|这张|那张|上一张)(?:作为参考|为参考|为底稿)?\s*[，,]?\s*(?=画|绘制|生成|制作|做|创作)""")
    private val referenceIntro = pattern("""^(?:参考|用|基于|按照|根据|照着)""")
    private val imageVideoCue = pattern("""^图生视频|动起来|^(?:animate|turn)\b|^(?:把|将|用).{0,40}?(?:照片|图片|参考图|封面|附件).{0,40}?(?:做成|转成|变成|生成|改成|制作)""")
    private val conversationReference = pattern("""(?:刚才|刚刚|刚提到的|之前|前面|上面|上一条|上条|前一条).{0,12}?(?:设定|描述|提示词|角色|说的|写的|样子|人设|信息)|(?:这个|那个|这段|那段|上文|你给的|你写的|你说的|我写的|我说的|你的|我的).{0,6}?(?:描述|提示词|设定|角色|人设)|(?:画|绘制|生成|出图|发|来).{0,20}?(?:你自己|你的(?:外貌|样子|头像|照片)|自拍|(?:扮演里|戏里)的你)|(?:把|将)(?:它|这个角色)\s*(?:画|绘制)出来|\bdraw\s+(?:it|that)\b|\b(?:above|previous|earlier)\b.{0,24}\b(?:description|prompt|character|scene)\b""")
    private val contextLead = pattern("""^(?:(?:就)?(?:按(?:照)?|根据|照着|参考|用|基于)|把|将).{1,36}?(?:设定|描述|提示词|角色|说的|写的|样子|人设|信息)\s*[，,]?\s*(?:来|再|直接)?\s*(?=(?:给我|帮我)?(?:画|绘制|生成|出|做|来))""")
    private val shortContextLead = pattern("""^(?:就)?(?:按(?:照)?|照着|参考|根据)(?:刚才|刚刚|前面|上面|上文|上一条|上条|之前)(?:的|那个|这个)?[，,\s]*(?:来|再|直接)?\s*(?=(?:给我|帮我)?(?:画|绘制|生成|出|做|来))""")
    private val directImage = pattern("""^(?:(?:出图|生一张图)|(?:出|来|给我来).{0,12}?(?:一张|一幅|张).{0,24}?(?:图(?!片生成|标|表)|插画|海报|封面|照片|壁纸|头像)|(?:发|来|给).{0,16}?(?:你的(?:照片|自拍)|一张自拍)|(?:把|将)(?:它|这个角色)\s*(?:画|绘制)出来|\bdraw\s+(?:it|that)\b)""")
    private val textOnlyRequest = pattern("""(?:先别|别|不要|暂时不|不用)\s*(?:实际|真的|直接)?\s*(?:生图|出图|生成(?:图片|视频)|画图)|(?:只|仅)(?:需要|要|写|给|提供|输出)\s*(?:我)?\s*(?:文字|提示词|文案|脚本)|\b(?:don.t|do not)\s+(?:actually\s+)?(?:draw|generate|create)\b""")
    private val urls = pattern("""https?://[^\s]+""")
    private val researchAction = pattern("""^(?:查证|核实|核对|查阅|搜索|查找|verify|research|check)""")
    private val referenceSearch = pattern("""^(?:搜(?:索)?|找|查找|收集).{0,60}?(?:参考图|图片|照片|官图)|^(?:find|search for|look up)\b.{0,60}\b(?:reference|image|photo)s?\b""")
    private val skipReferenceSearch = pattern("""(?:不要|不用|别|无需)\s*(?:联网|找图|搜图|搜索|找参考图|参考图)|\b(?:no reference images?|without (?:a )?reference|(?:don.t|do not) search)\b""")
    private val modelCreationAction = pattern("""(?:给我|帮我|请|直接|试着|就|把|能不能|麻烦).{0,28}(?:画|绘制|生图|出图|生成(?:一段|一张|图片|视频)|做成视频|动起来|来一张|来一幅)|(?:画|绘制|出|发|来)(?:一张|一幅|张)|(?:把|将).{0,30}(?:画出来|做成视频|动起来)|(?:画|绘制|生成)(?:出来|一下|吧)|(?:draw|generate|create|animate)\s+(?:it|that|(?:an?|me)\b|this)""")
    private val creationAssent = pattern("""^\s*(?:(?:好[的啊吧么]?|行[啊吧]?|可以|yes|sure|sounds good|okay|ok)(?:[，,。！!.\s]+(?:(?:那)?就)?(?:来吧|开始吧|做吧|画吧|直接来|go ahead|do it|please))?|(?:(?:好[的啊吧么]?|行[啊吧]?|可以)[，,。！!.\s]+)?(?:那)?(?:就)?按(?:刚才|之前|前面|上面|这个|那个)(?:的设定|的描述|的提示词|的)?(?:来|做|画)?|来吧|开始吧|做吧|画吧|直接来|go ahead|do it)[，,。！!?.\s]*$""")
    private val priorCreationOffer = pattern("""画图|生图|出图|画(?:一张|一幅|张|出来|给)|绘制|生成(?:图片|图像|视频|一张|一段)|(?:生成|创作).{0,20}(?:海报|插画|视频)|\b(?:draw|generate|create|animate)\b.{0,46}\b(?:image|illustration|picture|video|poster|it)\b""")

    private const val capabilityLead = """^\s*(?:那(?:么)?[，,\s]*)?(?:(?:你(?:自己|们|这边|这里)?|纸蝴蝶|PaperButterfly|这个(?:对话|应用|App))\s*)?(?:现在\s*)?(?:有没有|没有|有|支持|能不能|能否|能|会不会|会|可不可以|可以)\s*(?:直接|自己|实际|调用|做)?\s*"""
    private const val capabilityEnd = """(?:的)?(?:工具|功能|能力)?\s*[吗么呢]?[？?。！!]?\s*$"""
    private val imageAvailability = pattern(capabilityLead + """(?:画图|绘图|生图|出图|文生图|图生图|画画|生成(?:图片|图像|图))""" + capabilityEnd)
    private val videoAvailability = pattern(capabilityLead + """(?:文生视频|图生视频|生视频|生成视频|制作视频)""" + capabilityEnd)
    private val imageAvailabilityEnglish = pattern("""^\s*(?:do you have (?:an? )?(?:drawing|image generation) tool|can you (?:draw|generate images|create images))\s*[?!.]?\s*$""")
    private val videoAvailabilityEnglish = pattern("""^\s*(?:do you have (?:a )?video generation tool|can you (?:generate|create) videos)\s*[?!.]?\s*$""")

    private fun mediaAvailabilityQuestion(message: String): CreatedMedia.Kind? = when {
        imageAvailability.containsMatchIn(message) || imageAvailabilityEnglish.containsMatchIn(message) -> CreatedMedia.Kind.IMAGE
        videoAvailability.containsMatchIn(message) || videoAvailabilityEnglish.containsMatchIn(message) -> CreatedMedia.Kind.VIDEO
        else -> null
    }

    private fun creationSteps(
        message: String,
        currentImages: List<ChatImageReference>,
        latestImages: () -> List<ChatImageReference>
    ): List<ChatCreationPlan.Step>? {
        val text = urls.replace(message, " ")
        if (textOnlyRequest.containsMatchIn(text)) return null
        val parts = sequence.split(text, limit = 4)
        val first = command(parts.first())
        val second = command(parts.getOrElse(1) { "" })
        val third = command(parts.getOrElse(2) { "" })
        val lead = listOf(referenceLead, contextLead, shortContextLead).firstNotNullOfOrNull { it.find(first) }
        val firstAction = command(if (lead == null) first else first.substring(lead.range.last + 1))

        val selection = ImageSelection(first)
        fun currentImageInput() = imageInput(selection.resolve(currentImages, latestImages))

        fun imageStep(action: String, searchFirst: Boolean = false): ChatCreationPlan.Step {
            val references = when {
                currentImages.isNotEmpty() || selection.isExplicit || contextualImage.containsMatchIn(action) || suppliedImage.containsMatchIn(action) ->
                    ChatCreationPlan.ImageReferences.Input(currentImageInput())
                skipReferenceSearch.containsMatchIn(text) -> ChatCreationPlan.ImageReferences.None
                searchFirst -> ChatCreationPlan.ImageReferences.Search
                else -> ChatCreationPlan.ImageReferences.Automatic
            }
            return ChatCreationPlan.Step.Image(references)
        }

        fun imageSequence(image: ChatCreationPlan.Step, followedBy: String): List<ChatCreationPlan.Step> =
            if (isVideoCommand(followedBy)) listOf(image, ChatCreationPlan.Step.ImageToVideo(ChatCreationPlan.ImageInput.PreviousStep))
            else listOf(image)

        if (isImageCommand(firstAction)) {
            return imageSequence(imageStep(first), followedBy = second)
        }
        if (referenceSearch.containsMatchIn(first) && isImageCommand(second)) {
            return imageSequence(imageStep(second, searchFirst = true), followedBy = third)
        }
        if (referenceIntro.containsMatchIn(first) && selection.isExplicit && isImageCommand(second)) {
            return imageSequence(imageStep(first), followedBy = third)
        }
        if (conversationReference.containsMatchIn(first) && isImageCommand(second)) {
            return imageSequence(imageStep(first), followedBy = third)
        }
        if (isVideoCommand(firstAction)) {
            val usesImage = !firstAction.startsWith("文生视频") && (currentImages.isNotEmpty() || imageVideoCue.containsMatchIn(first) ||
                selection.isExplicit || suppliedImage.containsMatchIn(first))
            return listOf(if (usesImage) ChatCreationPlan.Step.ImageToVideo(currentImageInput()) else ChatCreationPlan.Step.TextToVideo)
        }
        return null
    }

    private fun command(text: String): String = politePrefix.replaceFirst(text, "").trim()

    private fun isImageCommand(text: String): Boolean =
        (imageAction.containsMatchIn(text) || directImage.containsMatchIn(text)) &&
            !dataWidget.containsMatchIn(text) && !discussion.containsMatchIn(text) && !textDeliverable.containsMatchIn(text)

    private fun isVideoCommand(text: String): Boolean =
        (videoAction.containsMatchIn(text) || convertToVideo.containsMatchIn(text)) &&
            !discussion.containsMatchIn(text) && !textDeliverable.containsMatchIn(text)

    private fun pattern(raw: String): Regex = Regex(raw, RegexOption.IGNORE_CASE)
}
