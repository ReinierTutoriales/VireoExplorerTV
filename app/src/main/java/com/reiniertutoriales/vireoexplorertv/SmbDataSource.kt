package com.reiniertutoriales.vireoexplorertv

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DataSourceException
import androidx.media3.common.PlaybackException
import com.hierynomus.msdtyp.AccessMask
import com.hierynomus.mssmb2.SMB2CreateDisposition
import com.hierynomus.mssmb2.SMB2CreateOptions
import com.hierynomus.mssmb2.SMB2ShareAccess
import com.hierynomus.protocol.transport.TransportException
import com.hierynomus.smbj.SMBClient
import com.hierynomus.smbj.SmbConfig
import com.hierynomus.smbj.auth.AuthenticationContext
import com.hierynomus.smbj.connection.Connection
import com.hierynomus.smbj.server.Server
import com.hierynomus.smbj.session.SMB2GuestSigningRequiredException
import com.hierynomus.smbj.session.Session
import com.hierynomus.smbj.share.DiskShare
import com.hierynomus.smbj.share.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.Closeable
import java.io.FilterInputStream
import java.io.InputStream
import java.io.IOException
import java.util.EnumSet
import java.util.concurrent.TimeUnit

// Only explicitly read-only operations can be replayed after a lost connection.
internal suspend fun <T, R> retrySmbReadOnly(
    readOnly: Boolean, failure: Exception, reconnect: () -> T?, operation: suspend (T) -> R
): R {
    if (!readOnly || failure is CancellationException) throw failure
    val recovered = reconnect() ?: throw failure
    return operation(recovered)
}

/** Whether there is nothing to prove who the person is, so the server decides if it lets them in. */
internal fun isGuestLogon(user: String, password: CharArray): Boolean = user.isBlank() || password.isEmpty()

/**
 * A guest has no key to sign with, so signing is optional for a [guest] logon and only there: with a
 * password, a server that answers as guest or unsigned is rejected.
 */
internal fun smbClient(network: android.net.Network?, guest: Boolean) = SMBClient(
    SmbConfig.builder()
        // SMBJ's receive loop also waits on an idle connection.
        // Bound individual requests and keep the default idle socket behavior.
        .withTimeout(10, TimeUnit.SECONDS)
        .withSigningRequired(!guest)
        .apply { network?.socketFactory?.let { withSocketFactory(it) } }
        .build()
)

/**
 * Some servers ask for signing and still let guests in unsigned, since a guest has no key; SMBJ refuses that.
 * Drops the requirement that the server announced, for this connection only.
 */
private fun Connection.acceptUnsignedGuest() {
    val announced = connectionContext.server
    connectionContext.server = Server(announced.serverName, announced.port).apply {
        init(
            announced.serverGUID, announced.dialectRevision,
            announced.securityMode and SMB2_NEGOTIATE_SIGNING_REQUIRED.inv(), announced.capabilities,
        )
    }
}

// MS-SMB2 2.2.4, SecurityMode.
private const val SMB2_NEGOTIATE_SIGNING_REQUIRED = 0x02

/** The server does not let anyone in without a password. */
internal class SmbPasswordRequiredException(cause: Exception?) : IOException("SMB password required", cause)

private val GUEST_NAMES = setOf("guest", "invitado")

/**
 * Logs in with the account. Without a password it also tries the server's guest and anonymous access, when
 * the name is blank or a guest's, or when the server already treats the person as a guest.
 */
internal fun Connection.logOn(user: String, password: CharArray, domain: String): Session {
    val account = AuthenticationContext(user, password, domain)
    if (!isGuestLogon(user, password)) return authenticate(account)
    val named = user.isNotBlank()
    val asksForGuest = !named || user.trim().lowercase() in GUEST_NAMES
    val attempts = listOfNotNull(
        account.takeIf { named },
        AuthenticationContext.guest().takeIf { asksForGuest },
        AuthenticationContext.anonymous(),
    )
    var rejected: Exception? = null
    for (attempt in attempts) {
        try {
            return try {
                authenticate(attempt)
            } catch (_: SMB2GuestSigningRequiredException) {
                acceptUnsignedGuest()
                authenticate(attempt)
            }
        } catch (e: TransportException) {
            throw e
        } catch (e: Exception) {
            // SMBJ also fails with a NullPointerException when the server wants an anonymous session signed.
            rejected = rejected ?: e
            if (!asksForGuest) break
        }
    }
    throw SmbPasswordRequiredException(rejected)
}

internal class SmbShareSession(endpoint: SmbEndpoint) : Closeable {
    private val host = endpoint.host
    private val port = endpoint.port
    private val network = endpoint.network
    private val shareName = endpoint.share
    private val user = endpoint.user
    private val domain = endpoint.domain
    private val secret = endpoint.password.copyOf()

    private val lock = Any()
    private var client: SMBClient? = null
    private var connection: Connection? = null
    private var session: Session? = null
    private var share: DiskShare? = null
    private var closed = false

    private fun connectLocked(): DiskShare {
        check(!closed) { "SMB session closed" }
        val existing = share
        if (existing != null && existing.isConnected && connection?.isConnected == true) {
            return existing
        }
        closeResourcesLocked()
        val password = secret.copyOf()
        try {
            val smbClient = smbClient(network, isGuestLogon(user, password))
            client = smbClient
            val conn = smbClient.connect(host, port)
            connection = conn
            val sess = conn.logOn(user, password, domain)
            session = sess
            val disk = sess.connectShare(shareName) as DiskShare
            share = disk
            return disk
        } catch (e: Exception) {
            closeResourcesLocked()
            throw e
        } finally {
            password.fill('\u0000')
        }
    }

    private fun acquireShare(): DiskShare = synchronized(lock) { connectLocked() }

    private fun reconnectAfterFailure(failedShare: DiskShare): DiskShare? = synchronized(lock) {
        if (closed) return null
        val current = share
        if (current != null && current !== failedShare && current.isConnected && connection?.isConnected == true) {
            return current
        }
        if (current == null || !current.isConnected || connection?.isConnected != true) {
            closeResourcesLocked()
            connectLocked()
        } else null
    }

    fun <T> execute(block: (DiskShare) -> T): T {
        val active = acquireShare()
        return try {
            block(active)
        } catch (first: Exception) {
            val reconnect = reconnectAfterFailure(active) ?: throw first
            block(reconnect)
        }
    }

    suspend fun <T> executeSuspend(retryReadOnly: Boolean = false, block: suspend (DiskShare) -> T): T = withContext(Dispatchers.IO) {
        val active = acquireShare()
        try {
            block(active)
        } catch (c: CancellationException) {
            throw c
        } catch (first: Exception) {
            retrySmbReadOnly(retryReadOnly, first, { reconnectAfterFailure(active) }, block)
        }
    }

    fun openReadOnlyFile(remotePath: String): File = execute { disk ->
        disk.openFile(
            remotePath,
            EnumSet.of(AccessMask.GENERIC_READ),
            null,
            EnumSet.of(SMB2ShareAccess.FILE_SHARE_READ),
            SMB2CreateDisposition.FILE_OPEN,
            EnumSet.of(SMB2CreateOptions.FILE_NON_DIRECTORY_FILE)
        )
    }

    // SMBJ uses the negotiated buffer and reads ahead for sequential transfers.
    // Keep positional DataSource reads for Media3 seeking, not for staging images.
    fun openReadOnlyStream(remotePath: String): InputStream {
        val handle = openReadOnlyFile(remotePath)
        return object : FilterInputStream(handle.inputStream) {
            override fun close() {
                handle.use { super.close() }
            }
        }
    }

    private fun closeResourcesLocked() {
        releaseQuietly { share?.close() }
        releaseQuietly { session?.close() }
        releaseQuietly { connection?.close() }
        releaseQuietly { client?.close() }
        share = null
        session = null
        connection = null
        client = null
    }

    override fun close() {
        synchronized(lock) {
            if (closed) return
            closed = true
            secret.fill('\u0000')
            closeResourcesLocked()
        }
    }

    fun closeAsync() {
        Thread { releaseQuietly { close() } }.apply {
            name = "vireo-smb-close"
            isDaemon = true
            start()
        }
    }
}

// Media3 extractors issue many small reads (Matroska element headers are a few bytes). SMBJ's
// File.read sends one SMB2 READ per call, so each small read cost a network round trip and a
// signed request: about 300 requests/s and 120 KB/s on a Wi-Fi TV. File.getInputStream reads
// blocks of the negotiated read size (up to SmbConfig's 1 MiB default) and keeps the next READ in
// flight. A seek reopens the DataSource at the new position; skip() before the first read only
// moves the stream offset without network I/O.
@UnstableApi
internal class SmbRangeReader(private val stream: java.io.InputStream, private var remaining: Long) : Closeable {
    fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (remaining == 0L) return C.RESULT_END_OF_INPUT
        val n = stream.read(buffer, offset, minOf(length.toLong(), remaining).toInt())
        if (n <= 0) throw IOException("Unexpected SMB end of file")
        remaining -= n
        return n
    }

    override fun close() = stream.close()
}

internal fun skipFully(stream: InputStream, count: Long) {
    var remaining = count
    while (remaining > 0L) {
        val skipped = stream.skip(remaining)
        if (skipped > 0L) {
            remaining -= skipped
            continue
        }
        // Fallback single-byte read per InputStream.skip contract to distinguish EOF from a 0-return skip.
        if (stream.read() == -1) throw IOException("SMB stream could not reach the requested position")
        remaining--
    }
}

@UnstableApi
internal class SmbDataSource(
    private val session: SmbShareSession,
    private val allowedPaths: Map<Uri, String>
) : BaseDataSource(true) {
    private var file: File? = null
    private var reader: SmbRangeReader? = null
    private var uri: Uri? = null
    private var started = false

    override fun open(dataSpec: DataSpec): Long {
        val path = allowedPaths[dataSpec.uri] ?: throw IOException("SMB URI outside playback session")
        transferInitializing(dataSpec)
        try {
            val f = session.openReadOnlyFile(path)
            file = f
            val size = f.fileInformation.standardInformation.endOfFile
            val position = dataSpec.position
            if (position > size) throw DataSourceException(PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE)
            val length = if (dataSpec.length == C.LENGTH_UNSET.toLong()) size - position else minOf(dataSpec.length, size - position)
            val stream = f.inputStream
            skipFully(stream, position)
            reader = SmbRangeReader(stream, length)
            uri = dataSpec.uri
            started = true
            transferStarted(dataSpec)
            return if (dataSpec.length == C.LENGTH_UNSET.toLong()) length else dataSpec.length
        } catch (e: Exception) {
            close()
            if (e is DataSourceException) throw e
            throw IOException("SMB open failed", e)
        }
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        val n = try {
            checkNotNull(reader).read(buffer, offset, length)
        } catch (e: IOException) {
            throw e
        } catch (e: Exception) {
            throw IOException("SMB read failed", e)
        }
        if (n > 0) bytesTransferred(n)
        return n
    }

    override fun getUri(): Uri? = uri

    override fun close() {
        try { reader?.close() } catch (_: Exception) {}
        try { file?.close() } catch (_: Exception) {}
        reader = null
        file = null
        uri = null
        if (started) {
            started = false
            transferEnded()
        }
    }
}
