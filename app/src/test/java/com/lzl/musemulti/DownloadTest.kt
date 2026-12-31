package com.lzl.musemulti

import com.lzl.musemulti.ui.DownloadPayload
import com.lzl.musemulti.ui.HttpDownload
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.util.Base64
import org.junit.Assert.*
import org.junit.Test

class DownloadTest {
    private fun inspect(bytes: ByteArray, type: String? = null, imageOnly: Boolean = false) =
        DownloadPayload.inspect(bytes, bytes.size, "photo.bin", type, null, imageOnly)

    @Test fun jpegAndPngUseRealFormatNotResponseExtension() {
        val jpeg = byteArrayOf(-1, -40, -1, 0)
        assertEquals("photo.jpg", inspect(jpeg, "image/png").name)
        val png = byteArrayOf(-119, 80, 78, 71, 13, 10, 26, 10)
        assertEquals("image/png", inspect(png, "application/octet-stream", true).mime)
    }

    @Test fun videoMp4WebmAndAvifAreDistinguished() {
        assertEquals("video/mp4", inspect("....ftypisom".toByteArray()).mime)
        assertEquals("video/webm", inspect(byteArrayOf(26, 69, -33, -93)).mime)
        assertEquals("image/avif", inspect("....ftypavif".toByteArray()).mime)
    }

    @Test fun longPressDoesNotDownloadAnImageLinkTargetAsAPhoto() {
        assertThrows(DownloadPayload.InvalidMedia::class.java) {
            inspect("....ftypisom".toByteArray(), null, true)
        }
    }

    @Test fun rejectsErrorResponseInsteadOfWritingPicture() {
        listOf("<html>sign in</html>", "{\"error\":\"expired\"}").forEach {
            assertThrows(DownloadPayload.InvalidMedia::class.java) {
                inspect(it.toByteArray(), "image/png")
            }
        }
    }

    @Test fun playlistIsNotSavedAsAVideo() {
        assertThrows(DownloadPayload.Playlist::class.java) {
            inspect("#EXTM3U\n#EXT-X-VERSION:3".toByteArray(), "video/mp4")
        }
    }

    @Test fun genericAttachmentsKeepTheirTypeAndName() {
        val info = inspect("%PDF-1.7".toByteArray(), "application/pdf; charset=binary")
        assertEquals("application/pdf", info.mime)
        assertEquals("photo.bin", info.name)
    }

    @Test fun base64ImageRoundTrip() {
        val data = "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII="
        val (input, mime) = DownloadPayload.inline("data:image/png;charset=utf-8;base64," + data.replace("=", "%3D"))
        val output = ByteArrayOutputStream()
        DownloadPayload.copy(input, output, -1)
        assertArrayEquals(Base64.getDecoder().decode(data), output.toByteArray())
        assertEquals("image/png", inspect(output.toByteArray(), mime, true).mime)
    }

    @Test fun dataUrlKeepsLiteralPlusAndEscapedBytes() {
        val (input, _) = DownloadPayload.inline("data:application/octet-stream,%ff+%20%2B%00")
        assertArrayEquals(byteArrayOf(-1,43,32,43,0), input.readBytes())
    }

    @Test fun malformedDataUrlsFail() {
        listOf("data:image/jpeg;base64,!!!!", "data:image/png;base64,QQ==BAD",
            "data:image/png,%GG", "data:image/png", "data:image/png,%89PNG%GG").forEach {
            assertThrows(DownloadPayload.InvalidData::class.java) { DownloadPayload.inline(it).first.readBytes() }
        }
    }

    @Test fun largeBase64PreservesEveryByte() {
        val bytes = ByteArray(1024*1024+13) { (it * 31).toByte() }
        val url = "data:video/mp4;base64," + Base64.getEncoder().encodeToString(bytes)
        val result = ByteArrayOutputStream()
        DownloadPayload.copy(DownloadPayload.inline(url).first, result, bytes.size.toLong())
        assertArrayEquals(bytes, result.toByteArray())
    }

    @Test fun emptyShortAndOverlongBodiesAreNotPublished() {
        for ((length, expected) in listOf(0 to -1L, 15 to 16L, 17 to 16L)) {
            assertThrows(EOFException::class.java) {
                DownloadPayload.copy(ByteArray(length).inputStream(), ByteArrayOutputStream(), expected)
            }
        }
    }

    @Test fun cookiesOnlyForSameHttpsOrigin() {
        val page = "https://muse.ai/p/private?id=x"
        assertEquals("https://muse.ai/", DownloadPayload.sameSecureOrigin(page, "https://muse.ai/file"))
        assertEquals("https://muse.ai:443/", DownloadPayload.sameSecureOrigin(page, "https://muse.ai:443/img"))
        for (url in listOf("https://cdn.muse.ai/a", "https://muse.ai.example.org/file", "https://muse.ai:444/",
            "https://muse.ai@other.example/img", "http://muse.ai/x", "blob:https://muse.ai/123", "data:,abc")) {
            assertNull(DownloadPayload.sameSecureOrigin(page, url))
        }
        assertNull(DownloadPayload.sameSecureOrigin(null, page))
    }

    @Test fun unsafeSchemesDoNotOpenNativeConnections() {
        for (url in listOf("file:///data/data/app", "content://test/file", "https://user@host.invalid/x")) {
            val error = assertThrows(HttpDownload.Failure::class.java) {
                HttpDownload.fetch(url, null, null, null) { _, _, _, _ -> fail() }
            }
            assertEquals(HttpDownload.Reason.BAD_URL, error.reason)
        }
    }
}
