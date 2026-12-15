package io.github.mads256h.nfvid.browse

import kotlinx.serialization.KSerializer
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl

/** An [HttpUrl] as its string, for the persisted library cache. */
object HttpUrlSerializer : KSerializer<HttpUrl> {
    override val descriptor = PrimitiveSerialDescriptor("okhttp3.HttpUrl", PrimitiveKind.STRING)

    override fun serialize(encoder: Encoder, value: HttpUrl) = encoder.encodeString(value.toString())

    override fun deserialize(decoder: Decoder): HttpUrl = decoder.decodeString().toHttpUrl()
}
