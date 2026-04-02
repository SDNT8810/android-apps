package com.sdnt.balenotifier

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit

class BaleApi(private val accessToken: String) {

    data class Peer(
        val type: Int,
        val id: Long,
        val accessHash: String = "0"
    )

    data class UnreadSnapshot(
        val totalUnread: Int,
        val dialogs: Map<String, Int>,
        val peers: Map<String, Peer>
    )

    data class CallLog(
        val id: String,
        val peer: Peer?,
        val video: Boolean,
        val duration: Int,
        val discardReason: Int
    )

    data class PeerMeta(
        val kind: String,
        val label: String,
        val nick: String? = null
    )

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .callTimeout(25, TimeUnit.SECONDS)
        .build()

    fun fetchUnreadSnapshot(): UnreadSnapshot {
        val foldersResp = parseGrpcWebResponse(
            callGrpc(
                "bale.messaging.v2.Messaging",
                "LoadFolders",
                encodeLoadFoldersRequest()
            )
        )
        val peers = decodeLoadFoldersResponse(foldersResp)
            .mapNotNull { it.peer }

        if (peers.isEmpty()) {
            return UnreadSnapshot(0, emptyMap(), emptyMap())
        }

        val peerDialogsResp = parseGrpcWebResponse(
            callGrpc(
                "bale.messaging.v2.Messaging",
                "LoadPeerDialogs",
                encodeLoadPeerDialogsRequest(peers)
            )
        )
        val dialogs = decodeLoadPeerDialogsResponse(peerDialogsResp)

        val unreadMap = linkedMapOf<String, Int>()
        val peerMap = linkedMapOf<String, Peer>()
        var total = 0
        for (dialog in dialogs) {
            val peer = dialog.peer ?: continue
            val count = dialog.unreadCount
            if (count <= 0) continue
            val key = peerKey(peer)
            unreadMap[key] = count
            peerMap[key] = peer
            total += count
        }

        return UnreadSnapshot(
            totalUnread = total,
            dialogs = unreadMap,
            peers = peerMap
        )
    }

    fun fetchActiveCalls(): Map<String, CallLog> {
        val resp = parseGrpcWebResponse(
            callGrpc(
                "bale.meet.v1.Meet",
                "GetOngoingCalls",
                emptyRequest()
            )
        )
        val calls = decodeGetOngoingCallsResponse(resp)
        return buildMap {
            for (call in calls) {
                if (call.id != "0") put(call.id, call)
            }
        }
    }

    fun resolvePeerMeta(peers: List<Peer>): Map<String, PeerMeta> {
        val result = linkedMapOf<String, PeerMeta>()
        val userPeers = peers.filter { it.type == 1 }
        val groupPeers = peers.filter { it.type != 1 }
        val userPeerById = userPeers.associateBy { it.id }
        val groupPeerById = groupPeers.associateBy { it.id }

        if (userPeers.isNotEmpty()) {
            val resp = parseGrpcWebResponse(
                callGrpc(
                    "bale.users.v1.Users",
                    "LoadUsers",
                    encodeLoadUsersRequest(userPeers)
                )
            )
            for (user in decodeLoadUsersResponse(resp)) {
                val peer = userPeerById[user.id] ?: Peer(type = 1, id = user.id)
                result[peerKey(peer)] = PeerMeta(
                    kind = if (user.isBot) "bot" else "user",
                    label = user.localName ?: user.name ?: user.nick ?: "user ${user.id}",
                    nick = user.nick
                )
            }
        }

        if (groupPeers.isNotEmpty()) {
            val resp = parseGrpcWebResponse(
                callGrpc(
                    "bale.groups.v1.Groups",
                    "LoadGroups",
                    encodeLoadGroupsRequest(groupPeers)
                )
            )
            for (group in decodeLoadGroupsResponse(resp)) {
                val isChannel = group.groupType == 1 || group.groupType == 2
                val peer = groupPeerById[group.id] ?: Peer(type = 2, id = group.id)
                result[peerKey(peer)] = PeerMeta(
                    kind = if (isChannel) "channel" else "group",
                    label = group.title ?: group.nick ?: "chat ${group.id}",
                    nick = group.nick
                )
            }
        }

        return result
    }

    private fun callGrpc(serviceName: String, methodName: String, bodyBuffer: ByteArray): ByteArray {
        val request = Request.Builder()
            .url("https://next-ws.bale.ai/$serviceName/$methodName")
            .post(bodyBuffer.toRequestBody("application/grpc-web+proto".toMediaType()))
            .header("content-type", "application/grpc-web+proto")
            .header("accept", "application/grpc-web+proto")
            .header("x-grpc-web", "1")
            .header("x-user-agent", "grpc-web-javascript/0.1")
            .header("te", "trailers")
            .header("mt_app_version", "150231")
            .header("mt_browser_type", "1")
            .header("mt_browser_version", "135.0.0.0")
            .header("mt_os_type", "4")
            .header("mt_session_id", System.currentTimeMillis().toString())
            .header("origin", "https://web.bale.ai")
            .header("referer", "https://web.bale.ai/")
            .header("cookie", "access_token=$accessToken")
            .build()

        client.newCall(request).execute().use { response ->
            val body = response.body?.bytes() ?: ByteArray(0)
            if (!response.isSuccessful) {
                throw IOException("$serviceName/$methodName failed (${response.code}): ${body.decodeToString()}")
            }
            return body
        }
    }

    private fun encodeLoadFoldersRequest(): ByteArray = grpcFrame(fieldVarint(1, 1L))

    private fun emptyRequest(): ByteArray = grpcFrame(byteArrayOf())

    private fun encodeLoadPeerDialogsRequest(peers: List<Peer>): ByteArray {
        val out = ByteArrayOutputStream()
        for (peer in peers) {
            out.write(fieldBytes(1, encodePeer(peer)))
        }
        return grpcFrame(out.toByteArray())
    }

    private fun encodeLoadUsersRequest(peers: List<Peer>): ByteArray {
        val out = ByteArrayOutputStream()
        for (peer in peers) {
            out.write(fieldBytes(1, encodeUserOutPeer(peer)))
        }
        return grpcFrame(out.toByteArray())
    }

    private fun encodeLoadGroupsRequest(peers: List<Peer>): ByteArray {
        val out = ByteArrayOutputStream()
        for (peer in peers) {
            out.write(fieldBytes(1, encodeGroupOutPeer(peer)))
        }
        return grpcFrame(out.toByteArray())
    }

    private fun encodePeer(peer: Peer): ByteArray {
        val out = ByteArrayOutputStream()
        if (peer.type != 0) out.write(fieldVarint(1, peer.type.toLong()))
        if (peer.id != 0L) out.write(fieldVarint(2, peer.id))
        if (peer.accessHash != "0") out.write(fieldVarint(3, peer.accessHash.toLongOrNull() ?: 0L))
        return out.toByteArray()
    }

    private fun encodeUserOutPeer(peer: Peer): ByteArray {
        val out = ByteArrayOutputStream()
        if (peer.id != 0L) out.write(fieldVarint(1, peer.id))
        if (peer.accessHash != "0") out.write(fieldVarint(2, peer.accessHash.toLongOrNull() ?: 0L))
        return out.toByteArray()
    }

    private fun encodeGroupOutPeer(peer: Peer): ByteArray {
        val out = ByteArrayOutputStream()
        if (peer.id != 0L) out.write(fieldVarint(1, peer.id))
        if (peer.accessHash != "0") out.write(fieldVarint(2, peer.accessHash.toLongOrNull() ?: 0L))
        return out.toByteArray()
    }

    private fun grpcFrame(messageBytes: ByteArray): ByteArray {
        val header = ByteArray(5)
        header[0] = 0
        val len = messageBytes.size
        header[1] = ((len ushr 24) and 0xff).toByte()
        header[2] = ((len ushr 16) and 0xff).toByte()
        header[3] = ((len ushr 8) and 0xff).toByte()
        header[4] = (len and 0xff).toByte()
        return header + messageBytes
    }

    private fun parseGrpcWebResponse(resp: ByteArray): ByteArray {
        if (resp.size < 5) throw IOException("Short gRPC-web response")

        var pos = 0
        val data = ByteArrayOutputStream()
        val trailers = StringBuilder()

        while (pos < resp.size) {
            if (pos + 5 > resp.size) throw IOException("Truncated gRPC-web frame header")
            val flag = resp[pos].toInt() and 0xff
            val len = ((resp[pos + 1].toInt() and 0xff) shl 24) or
                ((resp[pos + 2].toInt() and 0xff) shl 16) or
                ((resp[pos + 3].toInt() and 0xff) shl 8) or
                (resp[pos + 4].toInt() and 0xff)
            pos += 5
            if (pos + len > resp.size) throw IOException("Truncated gRPC-web frame payload")

            val payload = resp.copyOfRange(pos, pos + len)
            pos += len

            when (flag) {
                0x00 -> data.write(payload)
                0x80 -> trailers.append(payload.decodeToString())
                else -> throw IOException("Unsupported gRPC-web frame flag: $flag")
            }
        }

        val trailerText = trailers.toString()
        if (trailerText.contains("grpc-status:") && !Regex("grpc-status:\\s*0").containsMatchIn(trailerText)) {
            throw IOException("gRPC trailers error: ${trailerText.trim()}")
        }
        return data.toByteArray()
    }

    private fun fieldVarint(no: Int, value: Long): ByteArray {
        return encodeVarint(((no shl 3) or 0).toLong()) + encodeVarint(value)
    }

    private fun fieldBytes(no: Int, bytes: ByteArray): ByteArray {
        return encodeVarint(((no shl 3) or 2).toLong()) + encodeVarint(bytes.size.toLong()) + bytes
    }

    private fun encodeVarint(value: Long): ByteArray {
        var x = value
        val out = ByteArrayOutputStream()
        while (x and -128L != 0L) {
            out.write(((x and 0x7f) or 0x80).toInt())
            x = x ushr 7
        }
        out.write((x and 0x7f).toInt())
        return out.toByteArray()
    }

    private fun decodeVarint(buf: ByteArray, cursor: Cursor): Long {
        var result = 0L
        var shift = 0
        while (true) {
            if (cursor.pos >= buf.size) throw IOException("Unexpected EOF while decoding varint")
            val b = buf[cursor.pos++].toInt() and 0xff
            result = result or ((b and 0x7f).toLong() shl shift)
            if ((b and 0x80) == 0) return result
            shift += 7
            if (shift > 63) throw IOException("Varint too long")
        }
    }

    private fun readLengthDelimited(buf: ByteArray, cursor: Cursor): ByteArray {
        val len = decodeVarint(buf, cursor).toInt()
        val start = cursor.pos
        val end = start + len
        if (end > buf.size) throw IOException("Unexpected EOF while reading length-delimited field")
        cursor.pos = end
        return buf.copyOfRange(start, end)
    }

    private fun skipWire(buf: ByteArray, cursor: Cursor, wt: Int) {
        when (wt) {
            0 -> decodeVarint(buf, cursor)
            1 -> cursor.pos += 8
            2 -> {
                val len = decodeVarint(buf, cursor).toInt()
                cursor.pos += len
            }
            5 -> cursor.pos += 4
            else -> throw IOException("Unsupported wire type: $wt")
        }
        if (cursor.pos > buf.size) throw IOException("Unexpected EOF while skipping field")
    }

    private data class UnreadPeer(val peer: Peer?)
    private data class Dialog(val peer: Peer?, val unreadCount: Int)
    private data class User(
        val id: Long,
        val name: String?,
        val localName: String?,
        val nick: String?,
        val isBot: Boolean
    )
    private data class Group(
        val id: Long,
        val title: String?,
        val nick: String?,
        val groupType: Int
    )
    private data class Cursor(var pos: Int = 0)

    private fun decodePeer(buf: ByteArray): Peer {
        val cursor = Cursor()
        var type = 0
        var id = 0L
        var accessHash = "0"
        while (cursor.pos < buf.size) {
            val tag = decodeVarint(buf, cursor)
            val field = (tag ushr 3).toInt()
            val wt = (tag and 7).toInt()
            when {
                field == 1 && wt == 0 -> type = decodeVarint(buf, cursor).toInt()
                field == 2 && wt == 0 -> id = decodeVarint(buf, cursor)
                field == 3 && wt == 0 -> accessHash = decodeVarint(buf, cursor).toString()
                else -> skipWire(buf, cursor, wt)
            }
        }
        return Peer(type = type, id = id, accessHash = accessHash)
    }

    private fun decodeUnreadPeer(buf: ByteArray): UnreadPeer {
        val cursor = Cursor()
        var peer: Peer? = null
        while (cursor.pos < buf.size) {
            val tag = decodeVarint(buf, cursor)
            val field = (tag ushr 3).toInt()
            val wt = (tag and 7).toInt()
            when {
                field == 1 && wt == 2 -> peer = decodePeer(readLengthDelimited(buf, cursor))
                else -> skipWire(buf, cursor, wt)
            }
        }
        return UnreadPeer(peer)
    }

    private fun decodeLoadFoldersResponse(buf: ByteArray): List<UnreadPeer> {
        val cursor = Cursor()
        val out = mutableListOf<UnreadPeer>()
        while (cursor.pos < buf.size) {
            val tag = decodeVarint(buf, cursor)
            val field = (tag ushr 3).toInt()
            val wt = (tag and 7).toInt()
            when {
                field == 2 && wt == 2 -> out += decodeUnreadPeer(readLengthDelimited(buf, cursor))
                else -> skipWire(buf, cursor, wt)
            }
        }
        return out
    }

    private fun decodeDialog(buf: ByteArray): Dialog {
        val cursor = Cursor()
        var peer: Peer? = null
        var unreadCount = 0
        while (cursor.pos < buf.size) {
            val tag = decodeVarint(buf, cursor)
            val field = (tag ushr 3).toInt()
            val wt = (tag and 7).toInt()
            when {
                field == 1 && wt == 2 -> peer = decodePeer(readLengthDelimited(buf, cursor))
                field == 2 && wt == 0 -> unreadCount = decodeVarint(buf, cursor).toInt()
                else -> skipWire(buf, cursor, wt)
            }
        }
        return Dialog(peer = peer, unreadCount = unreadCount)
    }

    private fun decodeLoadPeerDialogsResponse(buf: ByteArray): List<Dialog> {
        val cursor = Cursor()
        val out = mutableListOf<Dialog>()
        while (cursor.pos < buf.size) {
            val tag = decodeVarint(buf, cursor)
            val field = (tag ushr 3).toInt()
            val wt = (tag and 7).toInt()
            when {
                field == 1 && wt == 2 -> out += decodeDialog(readLengthDelimited(buf, cursor))
                else -> skipWire(buf, cursor, wt)
            }
        }
        return out
    }

    private fun decodeCallLog(buf: ByteArray): CallLog {
        val cursor = Cursor()
        var id = "0"
        var peer: Peer? = null
        var video = false
        var duration = 0
        var discardReason = 0
        while (cursor.pos < buf.size) {
            val tag = decodeVarint(buf, cursor)
            val field = (tag ushr 3).toInt()
            val wt = (tag and 7).toInt()
            when {
                field == 1 && wt == 0 -> id = decodeVarint(buf, cursor).toString()
                field == 5 && wt == 0 -> video = decodeVarint(buf, cursor) != 0L
                field == 9 && wt == 2 -> peer = decodePeer(readLengthDelimited(buf, cursor))
                field == 10 && wt == 0 -> duration = decodeVarint(buf, cursor).toInt()
                field == 11 && wt == 0 -> discardReason = decodeVarint(buf, cursor).toInt()
                else -> skipWire(buf, cursor, wt)
            }
        }
        return CallLog(
            id = id,
            peer = peer,
            video = video,
            duration = duration,
            discardReason = discardReason
        )
    }

    private fun decodeGetOngoingCallsResponse(buf: ByteArray): List<CallLog> {
        val cursor = Cursor()
        val out = mutableListOf<CallLog>()
        while (cursor.pos < buf.size) {
            val tag = decodeVarint(buf, cursor)
            val field = (tag ushr 3).toInt()
            val wt = (tag and 7).toInt()
            when {
                field == 1 && wt == 2 -> out += decodeCallLog(readLengthDelimited(buf, cursor))
                else -> skipWire(buf, cursor, wt)
            }
        }
        return out
    }

    private fun decodeUser(buf: ByteArray): User {
        val cursor = Cursor()
        var id = 0L
        var name: String? = null
        var localName: String? = null
        var nick: String? = null
        var isBot = false
        while (cursor.pos < buf.size) {
            val tag = decodeVarint(buf, cursor)
            val field = (tag ushr 3).toInt()
            val wt = (tag and 7).toInt()
            when {
                field == 1 && wt == 0 -> id = decodeVarint(buf, cursor)
                field == 3 && wt == 2 -> name = readLengthDelimited(buf, cursor).decodeToString()
                (field == 4 || field == 9) && wt == 2 -> {
                    val nested = readLengthDelimited(buf, cursor)
                    val nestedCursor = Cursor()
                    var value: String? = null
                    while (nestedCursor.pos < nested.size) {
                        val ntag = decodeVarint(nested, nestedCursor)
                        val nf = (ntag ushr 3).toInt()
                        val nwt = (ntag and 7).toInt()
                        if (nf == 1 && nwt == 2) {
                            value = readLengthDelimited(nested, nestedCursor).decodeToString()
                            break
                        }
                        skipWire(nested, nestedCursor, nwt)
                    }
                    if (field == 4) localName = value else nick = value
                }
                field == 7 && wt == 2 -> {
                    val nested = readLengthDelimited(buf, cursor)
                    val nestedCursor = Cursor()
                    while (nestedCursor.pos < nested.size) {
                        val ntag = decodeVarint(nested, nestedCursor)
                        val nf = (ntag ushr 3).toInt()
                        val nwt = (ntag and 7).toInt()
                        if (nf == 1 && nwt == 0) {
                            isBot = decodeVarint(nested, nestedCursor) != 0L
                            break
                        }
                        skipWire(nested, nestedCursor, nwt)
                    }
                }
                else -> skipWire(buf, cursor, wt)
            }
        }
        return User(id = id, name = name, localName = localName, nick = nick, isBot = isBot)
    }

    private fun decodeLoadUsersResponse(buf: ByteArray): List<User> {
        val cursor = Cursor()
        val out = mutableListOf<User>()
        while (cursor.pos < buf.size) {
            val tag = decodeVarint(buf, cursor)
            val field = (tag ushr 3).toInt()
            val wt = (tag and 7).toInt()
            when {
                field == 1 && wt == 2 -> out += decodeUser(readLengthDelimited(buf, cursor))
                else -> skipWire(buf, cursor, wt)
            }
        }
        return out
    }

    private fun decodeGroup(buf: ByteArray): Group {
        val cursor = Cursor()
        var id = 0L
        var title: String? = null
        var nick: String? = null
        var groupType = 0
        while (cursor.pos < buf.size) {
            val tag = decodeVarint(buf, cursor)
            val field = (tag ushr 3).toInt()
            val wt = (tag and 7).toInt()
            when {
                field == 1 && wt == 0 -> id = decodeVarint(buf, cursor)
                field == 3 && wt == 2 -> title = readLengthDelimited(buf, cursor).decodeToString()
                field == 15 && wt == 0 -> groupType = decodeVarint(buf, cursor).toInt()
                field == 17 && wt == 2 -> {
                    val nested = readLengthDelimited(buf, cursor)
                    val nestedCursor = Cursor()
                    while (nestedCursor.pos < nested.size) {
                        val ntag = decodeVarint(nested, nestedCursor)
                        val nf = (ntag ushr 3).toInt()
                        val nwt = (ntag and 7).toInt()
                        if (nf == 1 && nwt == 2) {
                            nick = readLengthDelimited(nested, nestedCursor).decodeToString()
                            break
                        }
                        skipWire(nested, nestedCursor, nwt)
                    }
                }
                else -> skipWire(buf, cursor, wt)
            }
        }
        return Group(id = id, title = title, nick = nick, groupType = groupType)
    }

    private fun decodeLoadGroupsResponse(buf: ByteArray): List<Group> {
        val cursor = Cursor()
        val out = mutableListOf<Group>()
        while (cursor.pos < buf.size) {
            val tag = decodeVarint(buf, cursor)
            val field = (tag ushr 3).toInt()
            val wt = (tag and 7).toInt()
            when {
                field == 1 && wt == 2 -> out += decodeGroup(readLengthDelimited(buf, cursor))
                else -> skipWire(buf, cursor, wt)
            }
        }
        return out
    }

    companion object {
        fun extractAccessTokenFromCookieHeader(rawCookies: String?): String? {
            if (rawCookies.isNullOrBlank()) return null
            return rawCookies
                .split(';')
                .map { it.trim() }
                .firstOrNull { it.startsWith("access_token=") }
                ?.substringAfter('=')
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
        }

        fun peerKey(peer: Peer): String = "${peer.type}:${peer.id}"
    }
}
