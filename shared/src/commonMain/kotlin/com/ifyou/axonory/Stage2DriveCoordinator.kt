package com.ifyou.axonory

import com.ifyou.axonory.crypto.RecoveryKey
import com.ifyou.axonory.drive.AXONORY_GOOGLE_PROJECT
import com.ifyou.axonory.drive.DriveAccessTokenSource
import com.ifyou.axonory.drive.DriveHttp
import com.ifyou.axonory.drive.DriveHttpSession
import com.ifyou.axonory.drive.DriveTokenAuthorization
import com.ifyou.axonory.drive.DriveWait
import com.ifyou.axonory.drive.Stage2Cloud
import com.ifyou.axonory.drive.Stage2ExchangeRegistry
import com.ifyou.axonory.drive.defaultDriveWait
import com.ifyou.axonory.drive.stage2Binding
import kotlin.native.HiddenFromObjC

/** The signed-in account that an operation runs for. The token lives as long as the operation. */
class Stage2Access private constructor(internal val account: String, private val open: ((Stage2Cloud) -> Unit) -> Unit) {
    /** Opens its own connection for every step. */
    constructor(clientId: String, account: String, accessToken: String) : this(
        account,
        { block ->
            val session = DriveHttpSession()
            try {
                block(cloud(session.httpClient(), clientId, account, DriveAccessTokenSource { accessToken }, defaultDriveWait()))
            } finally {
                session.close()
            }
        },
    )

    internal fun <T : Any> use(block: (Stage2Cloud) -> T): T {
        var result: T? = null
        open { result = block(it) }
        return checkNotNull(result)
    }

    companion object {
        @HiddenFromObjC
        fun through(http: DriveHttp, clientId: String, account: String, tokens: DriveAccessTokenSource, wait: DriveWait) =
            Stage2Access(account) { block -> block(cloud(http, clientId, account, tokens, wait)) }

        private fun cloud(http: DriveHttp, clientId: String, account: String, tokens: DriveAccessTokenSource, wait: DriveWait) =
            Stage2Cloud(stage2Binding(account), http, DriveTokenAuthorization(AXONORY_GOOGLE_PROJECT, clientId, tokens, http), wait)
    }
}

/**
 * Stage 2: the encrypted synthetic store in `ax1.`, through the existing single write owner. It is a test of the scheme
 * that ADR 0010 proposes. The scheme is not reviewed, so no real note may pass here.
 *
 * The [store] keeps only ciphertext that waits for a confirmed upload. Results are codes, never keys or contents.
 */
class Stage2DriveCoordinator(owner: Stage1OwnerPort, store: Stage1StateStore, private val ring: SyncKeyRing) {
    private val engine = DriveStepEngine(owner, store, Stage2ExchangeRegistry()) { stage2Binding(it) }

    val busy: Boolean
        get() = engine.busy

    @HiddenFromObjC
    fun hasPendingPublication(account: String): Boolean = engine.hasPendingPublication(account)

    /** See [SyncKeyRing.nextRecoveryKey]. */
    fun nextRecoveryKey(use: Stage2KeyUse): String? = ring.nextRecoveryKey(use)

    fun createStore(access: Stage2Access, recoveryKey: String, onResult: (String) -> Unit) =
        withRecoveryKey(access, recoveryKey, Stage2KeyUse.CREATE, onResult) { CreateStore(access.account, ring, access::use, it) }

    fun unlock(access: Stage2Access, recoveryKey: String, onResult: (String) -> Unit) =
        withRecoveryKey(access, recoveryKey, use = null, onResult) { Unlock(access.account, ring, access::use, it) }

    fun changeRecoveryKey(access: Stage2Access, recoveryKey: String, onResult: (String) -> Unit) =
        withRecoveryKey(access, recoveryKey, Stage2KeyUse.CHANGE, onResult) { ChangeRecoveryKey(access.account, ring, access::use, it) }

    fun replaceKeys(access: Stage2Access, recoveryKey: String, onResult: (String) -> Unit) =
        withRecoveryKey(access, recoveryKey, Stage2KeyUse.REPLACE, onResult) { ReplaceKeys(access.account, ring, access::use, it) }

    fun leaveNote(access: Stage2Access, platform: String, timestamp: Long, onResult: (String) -> Unit) =
        execute(access, onResult) { LeaveNote(access.account, ring, access::use, platform, timestamp) }

    fun readOtherNote(access: Stage2Access, platform: String, onResult: (String) -> Unit) =
        execute(access, onResult) { ReadOtherNote(access.account, ring, access::use, platform) }

    fun deleteStore(access: Stage2Access, onResult: (String) -> Unit) =
        execute(access, onResult) { DeleteStore(access.account, ring, access::use) }

    private fun execute(access: Stage2Access, onResult: (String) -> Unit, operation: () -> Stage2Operation) =
        engine.execute(access.account, DriveResultFormat(), onResult, operation())

    private fun withRecoveryKey(
        access: Stage2Access,
        text: String,
        use: Stage2KeyUse?,
        onResult: (String) -> Unit,
        operation: (RecoveryKey) -> Stage2Operation,
    ): Stage1OperationHandle {
        val recovery = RecoveryKey.parse(text)
        if (recovery == null) {
            onResult("key_typo")
            return Stage1OperationHandle {}
        }
        return execute(
            access,
            { result ->
                if (use != null && stage2Succeeded(result)) ring.used(use)
                onResult(result)
            },
        ) { operation(recovery) }
    }
}

/** The recovery key of the operation is the one that opens the store now. */
fun stage2Succeeded(result: String): Boolean =
    result == "key_changed" || result == "old_key_left" || listOf("key_ready:", "rotated:").any(result::startsWith)
