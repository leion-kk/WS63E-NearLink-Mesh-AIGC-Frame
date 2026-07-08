object AiConfig {
    /** 阿里云 DashScope API Key（通义万相 + qwen-max） */
    const val DASHSCOPE_API_KEY = "sk-0a493bfbb2dc4912bc95b04f224c7f6d"

    const val IMAGE_API_URL =
        "https://dashscope.aliyuncs.com/api/v1/services/aigc/text2image/image-synthesis"
    const val TASK_QUERY_URL =
        "https://dashscope.aliyuncs.com/api/v1/tasks/%s"
    const val LLM_API_URL =
        "https://dashscope.aliyuncs.com/api/v1/services/aigc/text-generation/generation"
    const val LLM_MODEL = "qwen-max"
    const val IMAGE_MODEL = "wanx-v1"
    const val DEFAULT_IMAGE_SIZE = "1280*720"

    const val GENERATE_TIMEOUT_MS = 360_000L
    const val POLL_INTERVAL_MS = 3_000L
}
