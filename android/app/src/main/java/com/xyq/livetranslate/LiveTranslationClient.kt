package com.xyq.livetranslate

/** 实时协议共用的音频输入与字幕输出边界；采集和页面不依赖厂商协议。 */
interface LiveTranslationClient {
    fun start()
    fun stop()
    fun feedChunk(chunk: ByteArray)

    interface Listener {
        fun onState(state: String)
        fun onInputText(text: String)
        fun onOutputText(text: String)
        fun onOutputComplete() {}
    }
}
