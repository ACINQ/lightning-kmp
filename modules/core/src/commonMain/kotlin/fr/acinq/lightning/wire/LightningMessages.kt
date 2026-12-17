package fr.acinq.lightning.wire

import fr.acinq.bitcoin.*
import fr.acinq.bitcoin.crypto.musig2.IndividualNonce
import fr.acinq.bitcoin.io.ByteArrayInput
import fr.acinq.bitcoin.io.ByteArrayOutput
import fr.acinq.bitcoin.io.Input
import fr.acinq.bitcoin.io.Output
import fr.acinq.lightning.*
import fr.acinq.lightning.blockchain.fee.FeeratePerKw
import fr.acinq.lightning.channel.ChannelFlags
import fr.acinq.lightning.channel.ChannelSpendSignature
import fr.acinq.lightning.channel.ChannelType
import fr.acinq.lightning.router.Announcements
import fr.acinq.lightning.transactions.Transactions
import fr.acinq.lightning.utils.*
import fr.acinq.secp256k1.Hex
import io.ktor.utils.io.charsets.*
import io.ktor.utils.io.core.*
import kotlin.math.max
import kotlin.math.min

interface LightningMessage {

    /**
     * Once decrypted, lightning messages start with a 2-byte type that uniquely identifies the kind of message received.
     * See https://github.com/lightningnetwork/lightning-rfc/blob/master/01-messaging.md#lightning-message-format.
     */
    val type: Long

    fun write(out: Output)

    fun write(): ByteArray {
        val out = ByteArrayOutput()
        write(out)
        return out.toByteArray()
    }

    companion object {

        /**
         * @param input a single, complete message (typically received over the transport layer).
         * There is a very strong assumption that framing has been taken care of and that there are no missing or extra bytes.
         * Whatever we don't read will simply be ignored, as per the BOLTs.
         */
        fun decode(input: ByteArray): LightningMessage {
            val stream = ByteArrayInput(input)
            val code = LightningCodecs.u16(stream)
            return when (code.toLong()) {
                Init.type -> Init.read(stream)
                ChannelReestablish.type -> ChannelReestablish.read(stream)
                Warning.type -> Warning.read(stream)
                Error.type -> Error.read(stream)
                Ping.type -> Ping.read(stream)
                Pong.type -> Pong.read(stream)
                OpenDualFundedChannel.type -> OpenDualFundedChannel.read(stream)
                AcceptDualFundedChannel.type -> AcceptDualFundedChannel.read(stream)
                FundingCreated.type -> FundingCreated.read(stream)
                FundingSigned.type -> FundingSigned.read(stream)
                ChannelReady.type -> ChannelReady.read(stream)
                TxAddInput.type -> TxAddInput.read(stream)
                TxAddOutput.type -> TxAddOutput.read(stream)
                TxRemoveInput.type -> TxRemoveInput.read(stream)
                TxRemoveOutput.type -> TxRemoveOutput.read(stream)
                TxComplete.type -> TxComplete.read(stream)
                TxSignatures.type -> TxSignatures.read(stream)
                TxInitRbf.type -> TxInitRbf.read(stream)
                TxAckRbf.type -> TxAckRbf.read(stream)
                TxAbort.type -> TxAbort.read(stream)
                CommitSig.type -> CommitSig.read(stream)
                RevokeAndAck.type -> RevokeAndAck.read(stream)
                StartBatch.type -> StartBatch.read(stream)
                UpdateAddHtlc.type -> UpdateAddHtlc.read(stream)
                UpdateFailHtlc.type -> UpdateFailHtlc.read(stream)
                UpdateFailMalformedHtlc.type -> UpdateFailMalformedHtlc.read(stream)
                UpdateFulfillHtlc.type -> UpdateFulfillHtlc.read(stream)
                UpdateFee.type -> UpdateFee.read(stream)
                AnnouncementSignatures.type -> AnnouncementSignatures.read(stream)
                ChannelAnnouncement.type -> ChannelAnnouncement.read(stream)
                ChannelUpdate.type -> ChannelUpdate.read(stream)
                Shutdown.type -> Shutdown.read(stream)
                ClosingSigned.type -> ClosingSigned.read(stream)
                ClosingComplete.type -> ClosingComplete.read(stream)
                ClosingSig.type -> ClosingSig.read(stream)
                OnionMessage.type -> OnionMessage.read(stream)
                WillAddHtlc.type -> WillAddHtlc.read(stream)
                WillFailHtlc.type -> WillFailHtlc.read(stream)
                WillFailMalformedHtlc.type -> WillFailMalformedHtlc.read(stream)
                CancelOnTheFlyFunding.type -> CancelOnTheFlyFunding.read(stream)
                AddFeeCredit.type -> AddFeeCredit.read(stream)
                CurrentFeeCredit.type -> CurrentFeeCredit.read(stream)
                FCMToken.type -> FCMToken.read(stream)
                UnsetFCMToken.type -> UnsetFCMToken
                DNSAddressRequest.type -> DNSAddressRequest.read(stream)
                DNSAddressResponse.type -> DNSAddressResponse.read(stream)
                SwapInRefundRequest.type -> SwapInRefundRequest.read(stream)
                SwapInRefundSignatures.type -> SwapInRefundSignatures.read(stream)
                SwapInRefundFailure.type -> SwapInRefundFailure.read(stream)
                PhoenixAndroidLegacyInfo.type -> PhoenixAndroidLegacyInfo.read(stream)
                RecommendedFeerates.type -> RecommendedFeerates.read(stream)
                Stfu.type -> Stfu.read(stream)
                SpliceInit.type -> SpliceInit.read(stream)
                SpliceAck.type -> SpliceAck.read(stream)
                SpliceLocked.type -> SpliceLocked.read(stream)
                PeerStorageStore.type -> PeerStorageStore.read(stream)
                PeerStorageRetrieval.type -> PeerStorageRetrieval.read(stream)
                else -> UnknownMessage(code.toLong())
            }
        }

        fun encode(input: LightningMessage, out: Output) {
            LightningCodecs.writeU16(input.type.toInt(), out)
            input.write(out)
        }

        fun encode(input: LightningMessage): ByteArray {
            val out = ByteArrayOutput()
            encode(input, out)
            return out.toByteArray()
        }
    }
}

interface LightningMessageReader<T : LightningMessage> {
    fun read(input: Input): T
    fun read(bytes: ByteArray): T = read(ByteArrayInput(bytes))
    fun read(hex: String): T = read(Hex.decode(hex))
}

interface HtlcMessage : LightningMessage
interface SetupMessage : LightningMessage
interface RoutingMessage : LightningMessage
interface AnnouncementMessage : RoutingMessage
interface HasTimestamp : LightningMessage {
    val timestampSeconds: Long
}

interface UpdateMessage : LightningMessage, ForbiddenMessageDuringSplice

interface HtlcSettlementMessage : UpdateMessage {
    val id: Long
}

sealed class InteractiveTxMessage : LightningMessage
sealed class InteractiveTxConstructionMessage : InteractiveTxMessage()

interface HasTemporaryChannelId : LightningMessage {
    val temporaryChannelId: ByteVector32
}

interface HasChannelId : LightningMessage {
    val channelId: ByteVector32
}

interface HasSerialId : LightningMessage {
    val serialId: Long
}

interface HasChainHash : LightningMessage {
    val chainHash: BlockHash
}

interface ForbiddenMessageDuringSplice : LightningMessage

data class EncryptedPeerStorage(val data: ByteVector) {
    /** We don't want to log the encrypted channel backups, they take a lot of space. We only keep the first bytes to help correlate mobile/server backups. */
    override fun toString(): String {
        val bytes = data.take(min(data.size(), 10))
        return if (bytes.isEmpty()) "" else "$bytes (truncated)"
    }

    companion object {
        val empty: EncryptedPeerStorage = EncryptedPeerStorage(ByteVector.empty)
    }
}

/** Messages that require sending a PeerStorageStore before sending them so that we don't risk restoring a wallet with obsolete data. */
interface RequirePeerStorageStore

interface ChannelMessage

interface OnTheFlyFundingMessage : LightningMessage

data class Init(val features: Features, val tlvs: TlvStream<InitTlv> = TlvStream.empty()) : SetupMessage {
    val networks = tlvs.get<InitTlv.Networks>()?.chainHashes ?: listOf()
    val liquidityRates = tlvs.get<InitTlv.OptionWillFund>()?.rates

    constructor(features: Features, chainHashs: List<ByteVector32>, liquidityRates: LiquidityAds.WillFundRates?) : this(
        features,
        TlvStream(
            setOfNotNull(
                if (chainHashs.isNotEmpty()) InitTlv.Networks(chainHashs) else null,
                liquidityRates?.let { InitTlv.OptionWillFund(it) },
            )
        )
    )

    override val type: Long get() = Init.type

    override fun write(out: Output) {
        LightningCodecs.writeU16(0, out)
        features.toByteArray().let {
            LightningCodecs.writeU16(it.size, out)
            LightningCodecs.writeBytes(it, out)
        }
        TlvStreamSerializer(false, readers).write(tlvs, out)
    }

    companion object : LightningMessageReader<Init> {
        const val type: Long = 16

        @Suppress("UNCHECKED_CAST")
        val readers = mapOf(
            InitTlv.Networks.tag to InitTlv.Networks.Companion as TlvValueReader<InitTlv>,
            InitTlv.OptionWillFund.tag to InitTlv.OptionWillFund.Companion as TlvValueReader<InitTlv>,
        )

        override fun read(input: Input): Init {
            val gflen = LightningCodecs.u16(input)
            val globalFeatures = LightningCodecs.bytes(input, gflen)
            val lflen = LightningCodecs.u16(input)
            val localFeatures = LightningCodecs.bytes(input, lflen)
            val len = max(gflen, lflen)
            // merge features together
            val features = Features(ByteVector(globalFeatures.leftPaddedCopyOf(len).or(localFeatures.leftPaddedCopyOf(len))))
            val tlvs = TlvStreamSerializer(false, readers).read(input)
            return Init(features, tlvs)
        }
    }
}

data class Warning(override val channelId: ByteVector32, val data: ByteVector) : SetupMessage, HasChannelId {
    constructor(channelId: ByteVector32, message: String?) : this(channelId, ByteVector(message?.encodeToByteArray() ?: ByteArray(0)))
    constructor(message: String?) : this(ByteVector32.Zeroes, message)

    fun toAscii(): String = data.toByteArray().decodeToString()

    override val type: Long get() = Warning.type

    override fun write(out: Output) {
        LightningCodecs.writeBytes(channelId, out)
        LightningCodecs.writeU16(data.size(), out)
        LightningCodecs.writeBytes(data, out)
    }

    companion object : LightningMessageReader<Warning> {
        const val type: Long = 1

        override fun read(input: Input): Warning {
            return Warning(
                LightningCodecs.bytes(input, 32).toByteVector32(),
                LightningCodecs.bytes(input, LightningCodecs.u16(input)).toByteVector()
            )
        }
    }
}

data class Error(override val channelId: ByteVector32, val data: ByteVector) : SetupMessage, HasChannelId {
    constructor(channelId: ByteVector32, message: String?) : this(channelId, ByteVector(message?.encodeToByteArray() ?: ByteArray(0)))

    fun toAscii(): String = data.toByteArray().decodeToString()

    override val type: Long get() = Error.type

    override fun write(out: Output) {
        LightningCodecs.writeBytes(channelId, out)
        LightningCodecs.writeU16(data.size(), out)
        LightningCodecs.writeBytes(data, out)
    }

    companion object : LightningMessageReader<Error> {
        const val type: Long = 17

        override fun read(input: Input): Error {
            return Error(
                LightningCodecs.bytes(input, 32).toByteVector32(),
                LightningCodecs.bytes(input, LightningCodecs.u16(input)).toByteVector()
            )
        }
    }
}

data class Ping(val pongLength: Int, val data: ByteVector) : SetupMessage {
    override val type: Long get() = Ping.type

    override fun write(out: Output) {
        LightningCodecs.writeU16(pongLength, out)
        LightningCodecs.writeU16(data.size(), out)
        LightningCodecs.writeBytes(data, out)
    }

    companion object : LightningMessageReader<Ping> {
        const val type: Long = 18

        override fun read(input: Input): Ping {
            return Ping(LightningCodecs.u16(input), LightningCodecs.bytes(input, LightningCodecs.u16(input)).toByteVector())
        }
    }
}

data class Pong(val data: ByteVector) : SetupMessage {
    override val type: Long get() = Pong.type

    override fun write(out: Output) {
        LightningCodecs.writeU16(data.size(), out)
        LightningCodecs.writeBytes(data, out)
    }

    companion object : LightningMessageReader<Pong> {
        const val type: Long = 19

        override fun read(input: Input): Pong {
            return Pong(LightningCodecs.bytes(input, LightningCodecs.u16(input)).toByteVector())
        }
    }
}

data class TxAddInput(
    override val channelId: ByteVector32,
    override val serialId: Long,
    val previousTx: Transaction?,
    val previousTxOutput: Long,
    val sequence: UInt,
    val tlvs: TlvStream<TxAddInputTlv> = TlvStream.empty()
) : InteractiveTxConstructionMessage(), HasChannelId, HasSerialId {
    constructor(channelId: ByteVector32, serialId: Long, sharedInput: OutPoint, sequence: UInt) : this(
        channelId,
        serialId,
        null,
        sharedInput.index,
        sequence,
        TlvStream(TxAddInputTlv.SharedInputTxId(sharedInput.txid))
    )

    override val type: Long get() = TxAddInput.type
    val sharedInput: OutPoint? = tlvs.get<TxAddInputTlv.SharedInputTxId>()?.let { OutPoint(it.txId, previousTxOutput) }
    val swapInParamsLegacy = tlvs.get<TxAddInputTlv.SwapInParamsLegacy>()
    val swapInParams = tlvs.get<TxAddInputTlv.SwapInParams>()

    override fun write(out: Output) {
        LightningCodecs.writeBytes(channelId.toByteArray(), out)
        LightningCodecs.writeU64(serialId, out)
        when (previousTx) {
            null -> LightningCodecs.writeU16(0, out)
            else -> {
                val encodedTx = Transaction.write(previousTx)
                LightningCodecs.writeU16(encodedTx.size, out)
                LightningCodecs.writeBytes(encodedTx, out)
            }
        }
        LightningCodecs.writeU32(previousTxOutput.toInt(), out)
        LightningCodecs.writeU32(sequence.toInt(), out)
        TlvStreamSerializer(false, readers).write(tlvs, out)
    }

    companion object : LightningMessageReader<TxAddInput> {
        const val type: Long = 66

        @Suppress("UNCHECKED_CAST")
        val readers = mapOf(
            TxAddInputTlv.SharedInputTxId.tag to TxAddInputTlv.SharedInputTxId.Companion as TlvValueReader<TxAddInputTlv>,
            TxAddInputTlv.SwapInParamsLegacy.tag to TxAddInputTlv.SwapInParamsLegacy.Companion as TlvValueReader<TxAddInputTlv>,
            TxAddInputTlv.SwapInParams.tag to TxAddInputTlv.SwapInParams.Companion as TlvValueReader<TxAddInputTlv>,
        )

        override fun read(input: Input): TxAddInput = TxAddInput(
            LightningCodecs.bytes(input, 32).byteVector32(),
            LightningCodecs.u64(input),
            when (val txSize = LightningCodecs.u16(input)) {
                0 -> null
                else -> Transaction.read(LightningCodecs.bytes(input, txSize))
            },
            LightningCodecs.u32(input).toLong(),
            LightningCodecs.u32(input),
            TlvStreamSerializer(false, readers).read(input)
        )
    }
}

data class TxAddOutput(
    override val channelId: ByteVector32,
    override val serialId: Long,
    val amount: Satoshi,
    val pubkeyScript: ByteVector,
    val tlvs: TlvStream<TxAddOutputTlv> = TlvStream.empty()
) : InteractiveTxConstructionMessage(), HasChannelId, HasSerialId {
    override val type: Long get() = TxAddOutput.type

    override fun write(out: Output) {
        LightningCodecs.writeBytes(channelId.toByteArray(), out)
        LightningCodecs.writeU64(serialId, out)
        LightningCodecs.writeU64(amount.toLong(), out)
        LightningCodecs.writeU16(pubkeyScript.size(), out)
        LightningCodecs.writeBytes(pubkeyScript, out)
    }

    companion object : LightningMessageReader<TxAddOutput> {
        const val type: Long = 67

        override fun read(input: Input): TxAddOutput = TxAddOutput(
            LightningCodecs.bytes(input, 32).byteVector32(),
            LightningCodecs.u64(input),
            LightningCodecs.u64(input).sat,
            LightningCodecs.bytes(input, LightningCodecs.u16(input)).byteVector(),
        )
    }
}

data class TxRemoveInput(
    override val channelId: ByteVector32,
    override val serialId: Long,
    val tlvs: TlvStream<TxRemoveInputTlv> = TlvStream.empty()
) : InteractiveTxConstructionMessage(), HasChannelId, HasSerialId {
    override val type: Long get() = TxRemoveInput.type

    override fun write(out: Output) {
        LightningCodecs.writeBytes(channelId.toByteArray(), out)
        LightningCodecs.writeU64(serialId, out)
    }

    companion object : LightningMessageReader<TxRemoveInput> {
        const val type: Long = 68

        override fun read(input: Input): TxRemoveInput = TxRemoveInput(
            LightningCodecs.bytes(input, 32).byteVector32(),
            LightningCodecs.u64(input),
        )
    }
}

data class TxRemoveOutput(
    override val channelId: ByteVector32,
    override val serialId: Long,
    val tlvs: TlvStream<TxRemoveOutputTlv> = TlvStream.empty()
) : InteractiveTxConstructionMessage(), HasChannelId, HasSerialId {
    override val type: Long get() = TxRemoveOutput.type

    override fun write(out: Output) {
        LightningCodecs.writeBytes(channelId.toByteArray(), out)
        LightningCodecs.writeU64(serialId, out)
    }

    companion object : LightningMessageReader<TxRemoveOutput> {
        const val type: Long = 69

        override fun read(input: Input): TxRemoveOutput = TxRemoveOutput(
            LightningCodecs.bytes(input, 32).byteVector32(),
            LightningCodecs.u64(input),
        )
    }
}

data class TxComplete(
    override val channelId: ByteVector32,
    val tlvs: TlvStream<TxCompleteTlv> = TlvStream.empty()
) : InteractiveTxConstructionMessage(), HasChannelId {
    override val type: Long get() = TxComplete.type

    val swapInNonces: List<IndividualNonce> = tlvs.get<TxCompleteTlv.SwapInNonces>()?.nonces ?: listOf()
    val commitNonces: TxCompleteTlv.CommitNonces? = tlvs.get<TxCompleteTlv.CommitNonces>()
    val fundingNonce: IndividualNonce? = tlvs.get<TxCompleteTlv.FundingInputNonce>()?.nonce

    constructor(channelId: ByteVector32, commitNonce: IndividualNonce, nextCommitNonce: IndividualNonce, fundingNonce: IndividualNonce?, swapInNonces: List<IndividualNonce>) : this(
        channelId,
        TlvStream(
            setOfNotNull(
                if (swapInNonces.isNotEmpty()) TxCompleteTlv.SwapInNonces(swapInNonces) else null,
                TxCompleteTlv.CommitNonces(commitNonce, nextCommitNonce),
                fundingNonce?.let { TxCompleteTlv.FundingInputNonce(it) },
            ),
        ),
    )

    override fun write(out: Output) {
        LightningCodecs.writeBytes(channelId.toByteArray(), out)
        TlvStreamSerializer(false, readers).write(tlvs, out)
    }

    companion object : LightningMessageReader<TxComplete> {
        const val type: Long = 70

        @Suppress("UNCHECKED_CAST")
        val readers = mapOf(
            TxCompleteTlv.SwapInNonces.tag to TxCompleteTlv.SwapInNonces.Companion as TlvValueReader<TxCompleteTlv>,
            TxCompleteTlv.CommitNonces.tag to TxCompleteTlv.CommitNonces.Companion as TlvValueReader<TxCompleteTlv>,
            TxCompleteTlv.FundingInputNonce.tag to TxCompleteTlv.FundingInputNonce.Companion as TlvValueReader<TxCompleteTlv>,
        )

        override fun read(input: Input): TxComplete = TxComplete(LightningCodecs.bytes(input, 32).byteVector32(), TlvStreamSerializer(false, readers).read(input))
    }
}

data class TxSignatures(
    override val channelId: ByteVector32,
    val txId: TxId,
    val witnesses: List<ScriptWitness>,
    val tlvs: TlvStream<TxSignaturesTlv> = TlvStream.empty()
) : InteractiveTxMessage(), HasChannelId, RequirePeerStorageStore {
    constructor(
        channelId: ByteVector32,
        tx: Transaction,
        witnesses: List<ScriptWitness>,
        previousFundingSig: ChannelSpendSignature?,
        swapInUserSigs: List<ByteVector64>,
        swapInServerSigs: List<ByteVector64>,
        swapInUserPartialSigs: List<TxSignaturesTlv.PartialSignature>,
        swapInServerPartialSigs: List<TxSignaturesTlv.PartialSignature>
    ) : this(
        channelId,
        tx.txid,
        witnesses,
        TlvStream(
            setOfNotNull(
                previousFundingSig?.let {
                    when (it) {
                        is ChannelSpendSignature.IndividualSignature -> TxSignaturesTlv.PreviousFundingTxSig(it.sig)
                        is ChannelSpendSignature.PartialSignatureWithNonce -> TxSignaturesTlv.PreviousFundingTxPartialSig(it)
                    }
                },
                if (swapInUserSigs.isNotEmpty()) TxSignaturesTlv.SwapInUserSigs(swapInUserSigs) else null,
                if (swapInServerSigs.isNotEmpty()) TxSignaturesTlv.SwapInServerSigs(swapInServerSigs) else null,
                if (swapInUserPartialSigs.isNotEmpty()) TxSignaturesTlv.SwapInUserPartialSigs(swapInUserPartialSigs) else null,
                if (swapInServerPartialSigs.isNotEmpty()) TxSignaturesTlv.SwapInServerPartialSigs(swapInServerPartialSigs) else null,
            )
        ),
    )

    override val type: Long get() = TxSignatures.type

    val previousFundingTxSig: ByteVector64? = tlvs.get<TxSignaturesTlv.PreviousFundingTxSig>()?.sig
    val previousFundingTxPartialSig: ChannelSpendSignature.PartialSignatureWithNonce? = tlvs.get<TxSignaturesTlv.PreviousFundingTxPartialSig>()?.psig
    val swapInUserSigs: List<ByteVector64> = tlvs.get<TxSignaturesTlv.SwapInUserSigs>()?.sigs ?: listOf()
    val swapInServerSigs: List<ByteVector64> = tlvs.get<TxSignaturesTlv.SwapInServerSigs>()?.sigs ?: listOf()
    val swapInUserPartialSigs: List<TxSignaturesTlv.PartialSignature> = tlvs.get<TxSignaturesTlv.SwapInUserPartialSigs>()?.psigs ?: listOf()
    val swapInServerPartialSigs: List<TxSignaturesTlv.PartialSignature> = tlvs.get<TxSignaturesTlv.SwapInServerPartialSigs>()?.psigs ?: listOf()

    override fun write(out: Output) {
        LightningCodecs.writeBytes(channelId.toByteArray(), out)
        // Note that we encode the tx_hash instead of the tx_id to be consistent with other lightning messages.
        LightningCodecs.writeTxHash(TxHash(txId), out)
        LightningCodecs.writeU16(witnesses.size, out)
        witnesses.forEach { witness ->
            val witnessData = ScriptWitness.write(witness)
            LightningCodecs.writeU16(witnessData.size, out)
            LightningCodecs.writeBytes(witnessData, out)
        }
        TlvStreamSerializer(false, readers).write(tlvs, out)
    }

    companion object : LightningMessageReader<TxSignatures> {
        const val type: Long = 71

        @Suppress("UNCHECKED_CAST")
        val readers = mapOf(
            TxSignaturesTlv.PreviousFundingTxSig.tag to TxSignaturesTlv.PreviousFundingTxSig.Companion as TlvValueReader<TxSignaturesTlv>,
            TxSignaturesTlv.PreviousFundingTxPartialSig.tag to TxSignaturesTlv.PreviousFundingTxPartialSig.Companion as TlvValueReader<TxSignaturesTlv>,
            TxSignaturesTlv.SwapInUserSigs.tag to TxSignaturesTlv.SwapInUserSigs.Companion as TlvValueReader<TxSignaturesTlv>,
            TxSignaturesTlv.SwapInServerSigs.tag to TxSignaturesTlv.SwapInServerSigs.Companion as TlvValueReader<TxSignaturesTlv>,
            TxSignaturesTlv.SwapInUserPartialSigs.tag to TxSignaturesTlv.SwapInUserPartialSigs.Companion as TlvValueReader<TxSignaturesTlv>,
            TxSignaturesTlv.SwapInServerPartialSigs.tag to TxSignaturesTlv.SwapInServerPartialSigs.Companion as TlvValueReader<TxSignaturesTlv>,
        )

        override fun read(input: Input): TxSignatures {
            val channelId = LightningCodecs.bytes(input, 32).byteVector32()
            val txHash = LightningCodecs.txHash(input)
            val witnessCount = LightningCodecs.u16(input)
            val witnesses = (1..witnessCount).map {
                val witnessSize = LightningCodecs.u16(input)
                ScriptWitness.read(LightningCodecs.bytes(input, witnessSize))
            }
            return TxSignatures(channelId, TxId(txHash), witnesses, TlvStreamSerializer(false, readers).read(input))
        }
    }
}

data class TxInitRbf(
    override val channelId: ByteVector32,
    val lockTime: Long,
    val feerate: FeeratePerKw,
    val tlvs: TlvStream<TxInitRbfTlv> = TlvStream.empty()
) : InteractiveTxMessage(), HasChannelId {
    constructor(channelId: ByteVector32, lockTime: Long, feerate: FeeratePerKw, fundingContribution: Satoshi) : this(channelId, lockTime, feerate, TlvStream(TxInitRbfTlv.SharedOutputContributionTlv(fundingContribution)))

    val fundingContribution = tlvs.get<TxInitRbfTlv.SharedOutputContributionTlv>()?.amount ?: 0.sat
    val requireConfirmedInputs: Boolean = tlvs.get<TxInitRbfTlv.RequireConfirmedInputsTlv>()?.let { true } ?: false

    override val type: Long get() = TxInitRbf.type

    override fun write(out: Output) {
        LightningCodecs.writeBytes(channelId.toByteArray(), out)
        LightningCodecs.writeU32(lockTime.toInt(), out)
        LightningCodecs.writeU32(feerate.toLong().toInt(), out)
        TlvStreamSerializer(false, readers).write(tlvs, out)
    }

    companion object : LightningMessageReader<TxInitRbf> {
        const val type: Long = 72

        @Suppress("UNCHECKED_CAST")
        val readers = mapOf(
            TxInitRbfTlv.SharedOutputContributionTlv.tag to TxInitRbfTlv.SharedOutputContributionTlv.Companion as TlvValueReader<TxInitRbfTlv>,
            TxInitRbfTlv.RequireConfirmedInputsTlv.tag to TxInitRbfTlv.RequireConfirmedInputsTlv as TlvValueReader<TxInitRbfTlv>,
        )

        override fun read(input: Input): TxInitRbf = TxInitRbf(
            LightningCodecs.bytes(input, 32).byteVector32(),
            LightningCodecs.u32(input).toLong(),
            FeeratePerKw(LightningCodecs.u32(input).toLong().sat),
            TlvStreamSerializer(false, readers).read(input),
        )
    }
}

data class TxAckRbf(
    override val channelId: ByteVector32,
    val tlvs: TlvStream<TxAckRbfTlv> = TlvStream.empty()
) : InteractiveTxMessage(), HasChannelId {
    constructor(channelId: ByteVector32, fundingContribution: Satoshi) : this(channelId, TlvStream(TxAckRbfTlv.SharedOutputContributionTlv(fundingContribution)))

    val fundingContribution = tlvs.get<TxAckRbfTlv.SharedOutputContributionTlv>()?.amount ?: 0.sat
    val requireConfirmedInputs: Boolean = tlvs.get<TxAckRbfTlv.RequireConfirmedInputsTlv>()?.let { true } ?: false

    override val type: Long get() = TxAckRbf.type

    override fun write(out: Output) {
        LightningCodecs.writeBytes(channelId.toByteArray(), out)
        TlvStreamSerializer(false, readers).write(tlvs, out)
    }

    companion object : LightningMessageReader<TxAckRbf> {
        const val type: Long = 73

        @Suppress("UNCHECKED_CAST")
        val readers = mapOf(
            TxAckRbfTlv.SharedOutputContributionTlv.tag to TxAckRbfTlv.SharedOutputContributionTlv.Companion as TlvValueReader<TxAckRbfTlv>,
            TxAckRbfTlv.RequireConfirmedInputsTlv.tag to TxAckRbfTlv.RequireConfirmedInputsTlv as TlvValueReader<TxAckRbfTlv>,
        )

        override fun read(input: Input): TxAckRbf = TxAckRbf(
            LightningCodecs.bytes(input, 32).byteVector32(),
            TlvStreamSerializer(false, readers).read(input),
        )
    }
}

data class TxAbort(
    override val channelId: ByteVector32,
    val data: ByteVector,
    val tlvs: TlvStream<TxAbortTlv> = TlvStream.empty()
) : InteractiveTxMessage(), HasChannelId {
    constructor(channelId: ByteVector32, message: String?) : this(channelId, ByteVector(message?.encodeToByteArray() ?: ByteArray(0)))

    fun toAscii(): String = data.toByteArray().decodeToString()

    /** Swap-in inputs that our peer rejected. */
    val rejectedSwapInInputs: List<OutPoint> = tlvs.get<TxAbortTlv.RejectedSwapInInputs>()?.outPoints ?: listOf()

    override val type: Long get() = TxAbort.type

    override fun write(out: Output) {
        LightningCodecs.writeBytes(channelId, out)
        LightningCodecs.writeU16(data.size(), out)
        LightningCodecs.writeBytes(data, out)
        TlvStreamSerializer(false, readers).write(tlvs, out)
    }

    companion object : LightningMessageReader<TxAbort> {
        const val type: Long = 74

        @Suppress("UNCHECKED_CAST")
        val readers = mapOf(
            TxAbortTlv.RejectedSwapInInputs.tag to TxAbortTlv.RejectedSwapInInputs.Companion as TlvValueReader<TxAbortTlv>,
        )

        override fun read(input: Input): TxAbort = TxAbort(
            LightningCodecs.bytes(input, 32).byteVector32(),
            LightningCodecs.bytes(input, LightningCodecs.u16(input)).byteVector(),
            TlvStreamSerializer(false, readers).read(input),
        )
    }
}

data class OpenDualFundedChannel(
    override val chainHash: BlockHash,
    override val temporaryChannelId: ByteVector32,
    val fundingFeerate: FeeratePerKw,
    val commitmentFeerate: FeeratePerKw,
    val fundingAmount: Satoshi,
    val dustLimit: Satoshi,
    val maxHtlcValueInFlightMsat: Long, // this is not MilliSatoshi because it can exceed the total amount of MilliSatoshi
    val htlcMinimum: MilliSatoshi,
    val toSelfDelay: CltvExpiryDelta,
    val maxAcceptedHtlcs: Int,
    val lockTime: Long,
    val fundingPubkey: PublicKey,
    val revocationBasepoint: PublicKey,
    val paymentBasepoint: PublicKey,
    val delayedPaymentBasepoint: PublicKey,
    val htlcBasepoint: PublicKey,
    val firstPerCommitmentPoint: PublicKey,
    val secondPerCommitmentPoint: PublicKey,
    val channelFlags: ChannelFlags,
    val tlvStream: TlvStream<ChannelTlv> = TlvStream.empty()
) : ChannelMessage, HasTemporaryChannelId, HasChainHash {
    val channelType: ChannelType? get() = tlvStream.get<ChannelTlv.ChannelTypeTlv>()?.channelType
    val requestFunding: LiquidityAds.RequestFunding? get() = tlvStream.get<ChannelTlv.RequestFundingTlv>()?.request

    override val type: Long get() = OpenDualFundedChannel.type

    override fun write(out: Output) {
        LightningCodecs.writeBytes(chainHash.value, out)
        LightningCodecs.writeBytes(temporaryChannelId, out)
        LightningCodecs.writeU32(fundingFeerate.toLong().toInt(), out)
        LightningCodecs.writeU32(commitmentFeerate.toLong().toInt(), out)
        LightningCodecs.writeU64(fundingAmount.toLong(), out)
        LightningCodecs.writeU64(dustLimit.toLong(), out)
        LightningCodecs.writeU64(maxHtlcValueInFlightMsat, out)
        LightningCodecs.writeU64(htlcMinimum.toLong(), out)
        LightningCodecs.writeU16(toSelfDelay.toInt(), out)
        LightningCodecs.writeU16(maxAcceptedHtlcs, out)
        LightningCodecs.writeU32(lockTime.toInt(), out)
        LightningCodecs.writeBytes(fundingPubkey.value, out)
        LightningCodecs.writeBytes(revocationBasepoint.value, out)
        LightningCodecs.writeBytes(paymentBasepoint.value, out)
        LightningCodecs.writeBytes(delayedPaymentBasepoint.value, out)
        LightningCodecs.writeBytes(htlcBasepoint.value, out)
        LightningCodecs.writeBytes(firstPerCommitmentPoint.value, out)
        LightningCodecs.writeBytes(secondPerCommitmentPoint.value, out)
        val announceChannelFlag = if (channelFlags.announceChannel) 1 else 0
        val commitFeesFlag = if (channelFlags.nonInitiatorPaysCommitFees) 2 else 0
        LightningCodecs.writeByte(announceChannelFlag + commitFeesFlag, out)
        TlvStreamSerializer(false, readers).write(tlvStream, out)
    }

    companion object : LightningMessageReader<OpenDualFundedChannel> {
        const val type: Long = 64

        @Suppress("UNCHECKED_CAST")
        val readers = mapOf(
            ChannelTlv.UpfrontShutdownScriptTlv.tag to ChannelTlv.UpfrontShutdownScriptTlv.Companion as TlvValueReader<ChannelTlv>,
            ChannelTlv.ChannelTypeTlv.tag to ChannelTlv.ChannelTypeTlv.Companion as TlvValueReader<ChannelTlv>,
            ChannelTlv.RequireConfirmedInputsTlv.tag to ChannelTlv.RequireConfirmedInputsTlv as TlvValueReader<ChannelTlv>,
            ChannelTlv.RequestFundingTlv.tag to ChannelTlv.RequestFundingTlv as TlvValueReader<ChannelTlv>,
        )

        override fun read(input: Input): OpenDualFundedChannel {
            val chainHash = BlockHash(LightningCodecs.bytes(input, 32))
            val temporaryChannelId = ByteVector32(LightningCodecs.bytes(input, 32))
            val fundingFeerate = FeeratePerKw(LightningCodecs.u32(input).toLong().sat)
            val commitmentFeerate = FeeratePerKw(LightningCodecs.u32(input).toLong().sat)
            val fundingAmount = Satoshi(LightningCodecs.u64(input))
            val dustLimit = Satoshi(LightningCodecs.u64(input))
            val maxHtlcValueInFlightMsat = LightningCodecs.u64(input) // this is not MilliSatoshi because it can exceed the total amount of MilliSatoshi
            val htlcMinimum = MilliSatoshi(LightningCodecs.u64(input))
            val toSelfDelay = CltvExpiryDelta(LightningCodecs.u16(input))
            val maxAcceptedHtlcs = LightningCodecs.u16(input)
            val lockTime = LightningCodecs.u32(input).toLong()
            val fundingPubkey = PublicKey(LightningCodecs.bytes(input, 33))
            val revocationBasepoint = PublicKey(LightningCodecs.bytes(input, 33))
            val paymentBasepoint = PublicKey(LightningCodecs.bytes(input, 33))
            val delayedPaymentBasepoint = PublicKey(LightningCodecs.bytes(input, 33))
            val htlcBasepoint = PublicKey(LightningCodecs.bytes(input, 33))
            val firstPerCommitmentPoint = PublicKey(LightningCodecs.bytes(input, 33))
            val secondPerCommitmentPoint = PublicKey(LightningCodecs.bytes(input, 33))
            val encodedChannelFlags = LightningCodecs.byte(input).toByte()
            val channelFlags = ChannelFlags(announceChannel = encodedChannelFlags.toInt().and(1) != 0, nonInitiatorPaysCommitFees = encodedChannelFlags.toInt().and(2) != 0)
            val tlvs = TlvStreamSerializer(false, readers).read(input)
            return OpenDualFundedChannel(
                chainHash = chainHash,
                temporaryChannelId = temporaryChannelId,
                fundingFeerate = fundingFeerate,
                commitmentFeerate = commitmentFeerate,
                fundingAmount = fundingAmount,
                dustLimit = dustLimit,
                maxHtlcValueInFlightMsat = maxHtlcValueInFlightMsat,
                htlcMinimum = htlcMinimum,
                toSelfDelay = toSelfDelay,
                maxAcceptedHtlcs = maxAcceptedHtlcs,
                lockTime = lockTime,
                fundingPubkey = fundingPubkey,
                revocationBasepoint = revocationBasepoint,
                paymentBasepoint = paymentBasepoint,
                delayedPaymentBasepoint = delayedPaymentBasepoint,
                htlcBasepoint = htlcBasepoint,
                firstPerCommitmentPoint = firstPerCommitmentPoint,
                secondPerCommitmentPoint = secondPerCommitmentPoint,
                channelFlags = channelFlags,
                tlvStream = tlvs
            )
        }
    }
}

data class AcceptDualFundedChannel(
    override val temporaryChannelId: ByteVector32,
    val fundingAmount: Satoshi,
    val dustLimit: Satoshi,
    val maxHtlcValueInFlightMsat: Long, // this is not MilliSatoshi because it can exceed the total amount of MilliSatoshi
    val htlcMinimum: MilliSatoshi,
    val minimumDepth: Long,
    val toSelfDelay: CltvExpiryDelta,
    val maxAcceptedHtlcs: Int,
    val fundingPubkey: PublicKey,
    val revocationBasepoint: PublicKey,
    val paymentBasepoint: PublicKey,
    val delayedPaymentBasepoint: PublicKey,
    val htlcBasepoint: PublicKey,
    val firstPerCommitmentPoint: PublicKey,
    val secondPerCommitmentPoint: PublicKey,
    val tlvStream: TlvStream<ChannelTlv> = TlvStream.empty()
) : ChannelMessage, HasTemporaryChannelId {
    val channelType: ChannelType? get() = tlvStream.get<ChannelTlv.ChannelTypeTlv>()?.channelType
    val willFund: LiquidityAds.WillFund? get() = tlvStream.get<ChannelTlv.ProvideFundingTlv>()?.willFund
    val feeCreditUsed: MilliSatoshi = tlvStream.get<ChannelTlv.FeeCreditUsedTlv>()?.amount ?: 0.msat

    override val type: Long get() = AcceptDualFundedChannel.type

    override fun write(out: Output) {
        LightningCodecs.writeBytes(temporaryChannelId, out)
        LightningCodecs.writeU64(fundingAmount.toLong(), out)
        LightningCodecs.writeU64(dustLimit.toLong(), out)
        LightningCodecs.writeU64(maxHtlcValueInFlightMsat, out)
        LightningCodecs.writeU64(htlcMinimum.toLong(), out)
        LightningCodecs.writeU32(minimumDepth.toInt(), out)
        LightningCodecs.writeU16(toSelfDelay.toInt(), out)
        LightningCodecs.writeU16(maxAcceptedHtlcs, out)
        LightningCodecs.writeBytes(fundingPubkey.value, out)
        LightningCodecs.writeBytes(revocationBasepoint.value, out)
        LightningCodecs.writeBytes(paymentBasepoint.value, out)
        LightningCodecs.writeBytes(delayedPaymentBasepoint.value, out)
        LightningCodecs.writeBytes(htlcBasepoint.value, out)
        LightningCodecs.writeBytes(firstPerCommitmentPoint.value, out)
        LightningCodecs.writeBytes(secondPerCommitmentPoint.value, out)
        TlvStreamSerializer(false, readers).write(tlvStream, out)
    }

    companion object : LightningMessageReader<AcceptDualFundedChannel> {
        const val type: Long = 65

        @Suppress("UNCHECKED_CAST")
        val readers = mapOf(
            ChannelTlv.UpfrontShutdownScriptTlv.tag to ChannelTlv.UpfrontShutdownScriptTlv.Companion as TlvValueReader<ChannelTlv>,
            ChannelTlv.ChannelTypeTlv.tag to ChannelTlv.ChannelTypeTlv.Companion as TlvValueReader<ChannelTlv>,
            ChannelTlv.RequireConfirmedInputsTlv.tag to ChannelTlv.RequireConfirmedInputsTlv as TlvValueReader<ChannelTlv>,
            ChannelTlv.ProvideFundingTlv.tag to ChannelTlv.ProvideFundingTlv as TlvValueReader<ChannelTlv>,
            ChannelTlv.FeeCreditUsedTlv.tag to ChannelTlv.FeeCreditUsedTlv as TlvValueReader<ChannelTlv>,
        )

        override fun read(input: Input): AcceptDualFundedChannel = AcceptDualFundedChannel(
            ByteVector32(LightningCodecs.bytes(input, 32)),
            Satoshi(LightningCodecs.u64(input)),
            Satoshi(LightningCodecs.u64(input)),
            LightningCodecs.u64(input), // this is not MilliSatoshi because it can exceed the total amount of MilliSatoshi,
            MilliSatoshi(LightningCodecs.u64(input)),
            LightningCodecs.u32(input).toLong(),
            CltvExpiryDelta(LightningCodecs.u16(input)),
            LightningCodecs.u16(input),
            PublicKey(LightningCodecs.bytes(input, 33)),
            PublicKey(LightningCodecs.bytes(input, 33)),
            PublicKey(LightningCodecs.bytes(input, 33)),
            PublicKey(LightningCodecs.bytes(input, 33)),
            PublicKey(LightningCodecs.bytes(input, 33)),
            PublicKey(LightningCodecs.bytes(input, 33)),
            PublicKey(LightningCodecs.bytes(input, 33)),
            TlvStreamSerializer(false, readers).read(input)
        )
    }
}

data class FundingCreated(
    override val temporaryChannelId: ByteVector32,
    val fundingTxHash: ByteVector32,
    val fundingOutputIndex: Int,
    val signature: ByteVector64
) : ChannelMessage, HasTemporaryChannelId {
    override val type: Long get() = FundingCreated.type

    override fun write(out: Output) {
        LightningCodecs.writeBytes(temporaryChannelId, out)
        LightningCodecs.writeBytes(fundingTxHash, out)
        LightningCodecs.writeU16(fundingOutputIndex, out)
        LightningCodecs.writeBytes(signature, out)
    }

    companion object : LightningMessageReader<FundingCreated> {
        const val type: Long = 34

        override fun read(input: Input): FundingCreated {
            return FundingCreated(
                ByteVector32(LightningCodecs.bytes(input, 32)),
                ByteVector32(LightningCodecs.bytes(input, 32)),
                LightningCodecs.u16(input),
                ByteVector64(LightningCodecs.bytes(input, 64))
            )
        }
    }
}

data class FundingSigned(
    override val channelId: ByteVector32,
    val signature: ByteVector64,
) : ChannelMessage, HasChannelId {
    override val type: Long get() = FundingSigned.type

    override fun write(out: Output) {
        LightningCodecs.writeBytes(channelId, out)
        LightningCodecs.writeBytes(signature, out)
    }

    companion object : LightningMessageReader<FundingSigned> {
        const val type: Long = 35

        override fun read(input: Input): FundingSigned {
            return FundingSigned(
                ByteVector32(LightningCodecs.bytes(input, 32)),
                ByteVector64(LightningCodecs.bytes(input, 64)),
            )
        }
    }
}

data class ChannelReady(
    override val channelId: ByteVector32,
    val nextPerCommitmentPoint: PublicKey,
    val tlvStream: TlvStream<ChannelReadyTlv> = TlvStream.empty()
) : ChannelMessage, HasChannelId {

    constructor(channelId: ByteVector32, nextPerCommitmentPoint: PublicKey, alias: ShortChannelId, nextLocalNonce: IndividualNonce) : this(
        channelId,
        nextPerCommitmentPoint,
        TlvStream(ChannelReadyTlv.ShortChannelIdTlv(alias), ChannelReadyTlv.NextLocalNonce(nextLocalNonce))
    )

    override val type: Long get() = ChannelReady.type
    val alias: ShortChannelId? = tlvStream.get<ChannelReadyTlv.ShortChannelIdTlv>()?.alias
    val nextLocalNonce: IndividualNonce? = tlvStream.get<ChannelReadyTlv.NextLocalNonce>()?.nonce

    override fun write(out: Output) {
        LightningCodecs.writeBytes(channelId, out)
        LightningCodecs.writeBytes(nextPerCommitmentPoint.value, out)
        TlvStreamSerializer(false, readers).write(tlvStream, out)
    }

    companion object : LightningMessageReader<ChannelReady> {
        const val type: Long = 36

        @Suppress("UNCHECKED_CAST")
        val readers = mapOf(
            ChannelReadyTlv.ShortChannelIdTlv.tag to ChannelReadyTlv.ShortChannelIdTlv.Companion as TlvValueReader<ChannelReadyTlv>,
            ChannelReadyTlv.NextLocalNonce.tag to ChannelReadyTlv.NextLocalNonce.Companion as TlvValueReader<ChannelReadyTlv>,
        )

        override fun read(input: Input) = ChannelReady(
            ByteVector32(LightningCodecs.bytes(input, 32)),
            PublicKey(LightningCodecs.bytes(input, 33)),
            TlvStreamSerializer(false, readers).read(input)
        )
    }
}

data class Stfu(
    override val channelId: ByteVector32,
    val initiator: Boolean
) : SetupMessage, HasChannelId {
    override val type: Long get() = Stfu.type

    override fun write(out: Output) {
        LightningCodecs.writeBytes(channelId, out)
        LightningCodecs.writeByte(if (initiator) 1 else 0, out)
    }

    companion object : LightningMessageReader<Stfu> {
        const val type: Long = 2

        override fun read(input: Input): Stfu {
            return Stfu(
                ByteVector32(LightningCodecs.bytes(input, 32)),
                LightningCodecs.byte(input) == 1
            )
        }
    }
}

data class SpliceInit(
    override val channelId: ByteVector32,
    val fundingContribution: Satoshi,
    val feerate: FeeratePerKw,
    val lockTime: Long,
    val fundingPubkey: PublicKey,
    val tlvStream: TlvStream<ChannelTlv> = TlvStream.empty()
) : ChannelMessage, HasChannelId {
    override val type: Long get() = SpliceInit.type
    val requireConfirmedInputs: Boolean = tlvStream.get<ChannelTlv.RequireConfirmedInputsTlv>()?.let { true } ?: false
    val requestFunding: LiquidityAds.RequestFunding? = tlvStream.get<ChannelTlv.RequestFundingTlv>()?.request
    val channelType: ChannelType? = tlvStream.get<ChannelTlv.SpliceChannelTypeTlv>()?.channelType

    constructor(channelId: ByteVector32, fundingContribution: Satoshi, feerate: FeeratePerKw, lockTime: Long, fundingPubkey: PublicKey, requestFunding: LiquidityAds.RequestFunding?, channelType: ChannelType?) : this(
        channelId,
        fundingContribution,
        feerate,
        lockTime,
        fundingPubkey,
        TlvStream(
            setOfNotNull(
                requestFunding?.let { ChannelTlv.RequestFundingTlv(it) },
                channelType?.let { ChannelTlv.SpliceChannelTypeTlv(it) },
            )
        )
    )

    override fun write(out: Output) {
        LightningCodecs.writeBytes(channelId, out)
        LightningCodecs.writeInt64(fundingContribution.toLong(), out)
        LightningCodecs.writeU32(feerate.toLong().toInt(), out)
        LightningCodecs.writeU32(lockTime.toInt(), out)
        LightningCodecs.writeBytes(fundingPubkey.value, out)
        TlvStreamSerializer(false, readers).write(tlvStream, out)
    }

    companion object : LightningMessageReader<SpliceInit> {
        const val type: Long = 80

        @Suppress("UNCHECKED_CAST")
        private val readers = mapOf(
            ChannelTlv.RequireConfirmedInputsTlv.tag to ChannelTlv.RequireConfirmedInputsTlv as TlvValueReader<ChannelTlv>,
            ChannelTlv.RequestFundingTlv.tag to ChannelTlv.RequestFundingTlv as TlvValueReader<ChannelTlv>,
            ChannelTlv.SpliceChannelTypeTlv.tag to ChannelTlv.SpliceChannelTypeTlv as TlvValueReader<ChannelTlv>,
        )

        override fun read(input: Input): SpliceInit = SpliceInit(
            channelId = ByteVector32(LightningCodecs.bytes(input, 32)),
            fundingContribution = Satoshi(LightningCodecs.int64(input)),
            feerate = FeeratePerKw(LightningCodecs.u32(input).toLong().sat),
            lockTime = LightningCodecs.u32(input).toLong(),
            fundingPubkey = PublicKey(LightningCodecs.bytes(input, 33)),
            tlvStream = TlvStreamSerializer(false, readers).read(input)
        )
    }
}

data class SpliceAck(
    override val channelId: ByteVector32,
    val fundingContribution: Satoshi,
    val fundingPubkey: PublicKey,
    val tlvStream: TlvStream<ChannelTlv> = TlvStream.empty()
) : ChannelMessage, HasChannelId {
    override val type: Long get() = SpliceAck.type
    val requireConfirmedInputs: Boolean = tlvStream.get<ChannelTlv.RequireConfirmedInputsTlv>()?.let { true } ?: false
    val willFund: LiquidityAds.WillFund? = tlvStream.get<ChannelTlv.ProvideFundingTlv>()?.willFund
    val feeCreditUsed: MilliSatoshi = tlvStream.get<ChannelTlv.FeeCreditUsedTlv>()?.amount ?: 0.msat
    val channelType: ChannelType? = tlvStream.get<ChannelTlv.SpliceChannelTypeTlv>()?.channelType

    constructor(channelId: ByteVector32, fundingContribution: Satoshi, fundingPubkey: PublicKey, willFund: LiquidityAds.WillFund?, channelType: ChannelType?) : this(
        channelId,
        fundingContribution,
        fundingPubkey,
        TlvStream(
            setOfNotNull(
                willFund?.let { ChannelTlv.ProvideFundingTlv(it) },
                channelType?.let { ChannelTlv.SpliceChannelTypeTlv(it) }
            )
        )
    )

    override fun write(out: Output) {
        LightningCodecs.writeBytes(channelId, out)
        LightningCodecs.writeInt64(fundingContribution.toLong(), out)
        LightningCodecs.writeBytes(fundingPubkey.value, out)
        TlvStreamSerializer(false, readers).write(tlvStream, out)
    }

    companion object : LightningMessageReader<SpliceAck> {
        const val type: Long = 81

        @Suppress("UNCHECKED_CAST")
        private val readers = mapOf(
            ChannelTlv.RequireConfirmedInputsTlv.tag to ChannelTlv.RequireConfirmedInputsTlv as TlvValueReader<ChannelTlv>,
            ChannelTlv.ProvideFundingTlv.tag to ChannelTlv.ProvideFundingTlv as TlvValueReader<ChannelTlv>,
            ChannelTlv.FeeCreditUsedTlv.tag to ChannelTlv.FeeCreditUsedTlv.Companion as TlvValueReader<ChannelTlv>,
            ChannelTlv.SpliceChannelTypeTlv.tag to ChannelTlv.SpliceChannelTypeTlv as TlvValueReader<ChannelTlv>,
        )

        override fun read(input: Input): SpliceAck = SpliceAck(
            channelId = ByteVector32(LightningCodecs.bytes(input, 32)),
            fundingContribution = Satoshi(LightningCodecs.int64(input)),
            fundingPubkey = PublicKey(LightningCodecs.bytes(input, 33)),
            tlvStream = TlvStreamSerializer(false, readers).read(input)
        )
    }
}

data class SpliceLocked(
    override val channelId: ByteVector32,
    val fundingTxId: TxId,
    val tlvStream: TlvStream<ChannelTlv> = TlvStream.empty()
) : ChannelMessage, HasChannelId {
    override val type: Long get() = SpliceLocked.type

    override fun write(out: Output) {
        LightningCodecs.writeBytes(channelId, out)
        LightningCodecs.writeTxHash(TxHash(fundingTxId), out)
        TlvStreamSerializer(false, readers).write(tlvStream, out)
    }

    companion object : LightningMessageReader<SpliceLocked> {
        const val type: Long = 77

        private val readers = emptyMap<Long, TlvValueReader<ChannelTlv>>()

        override fun read(input: Input): SpliceLocked = SpliceLocked(
            channelId = ByteVector32(LightningCodecs.bytes(input, 32)),
            fundingTxId = TxId(LightningCodecs.txHash(input)),
            tlvStream = TlvStreamSerializer(false, readers).read(input)
        )
    }
}

/** This message is used to indicate that the next [batchSize] messages form a single logical message. */
data class StartBatch(override val channelId: ByteVector32, val batchSize: Int, val tlvStream: TlvStream<StartBatchTlv>) : ChannelMessage, HasChannelId {
    // We only support batches of [CommitSig] messages.
    constructor(channelId: ByteVector32, batchSize: Int) : this(channelId, batchSize, TlvStream(StartBatchTlv.MessageType(132)))

    override val type: Long get() = StartBatch.type

    override fun write(out: Output) {
        LightningCodecs.writeBytes(channelId, out)
        LightningCodecs.writeU16(batchSize, out)
        TlvStreamSerializer(false, readers).write(tlvStream, out)
    }

    companion object : LightningMessageReader<StartBatch> {
        const val type: Long = 127

        @Suppress("UNCHECKED_CAST")
        val readers: Map<Long, TlvValueReader<StartBatchTlv>> = mapOf(
            StartBatchTlv.MessageType.tag to StartBatchTlv.MessageType as TlvValueReader<StartBatchTlv>
        )

        override fun read(input: Input): StartBatch = StartBatch(
            channelId = ByteVector32(LightningCodecs.bytes(input, 32)),
            batchSize = LightningCodecs.u16(input),
            tlvStream = TlvStreamSerializer(false, readers).read(input)
        )
    }
}

data class UpdateAddHtlc(
    override val channelId: ByteVector32,
    val id: Long,
    val amountMsat: MilliSatoshi,
    val paymentHash: ByteVector32,
    val cltvExpiry: CltvExpiry,
    val onionRoutingPacket: OnionRoutingPacket,
    val tlvStream: TlvStream<UpdateAddHtlcTlv> = TlvStream.empty()
) : HtlcMessage, UpdateMessage, HasChannelId, ForbiddenMessageDuringSplice {
    override val type: Long get() = UpdateAddHtlc.type

    val pathKey: PublicKey? = tlvStream.get<UpdateAddHtlcTlv.PathKey>()?.publicKey
    val fundingFee: LiquidityAds.FundingFee? = tlvStream.get<UpdateAddHtlcTlv.FundingFeeTlv>()?.fee
    val usesOnTheFlyFunding: Boolean = fundingFee != null

    override fun write(out: Output) {
        LightningCodecs.writeBytes(channelId, out)
        LightningCodecs.writeU64(id, out)
        LightningCodecs.writeU64(amountMsat.toLong(), out)
        LightningCodecs.writeBytes(paymentHash, out)
        LightningCodecs.writeU32(cltvExpiry.toLong().toInt(), out)
        OnionRoutingPacketSerializer(OnionRoutingPacket.PaymentPacketLength).write(onionRoutingPacket, out)
        TlvStreamSerializer(false, readers).write(tlvStream, out)
    }

    companion object : LightningMessageReader<UpdateAddHtlc> {
        const val type: Long = 128

        @Suppress("UNCHECKED_CAST")
        private val readers = mapOf(
            UpdateAddHtlcTlv.PathKey.tag to UpdateAddHtlcTlv.PathKey as TlvValueReader<UpdateAddHtlcTlv>,
            UpdateAddHtlcTlv.FundingFeeTlv.tag to UpdateAddHtlcTlv.FundingFeeTlv as TlvValueReader<UpdateAddHtlcTlv>,
        )

        override fun read(input: Input): UpdateAddHtlc {
            val channelId = ByteVector32(LightningCodecs.bytes(input, 32))
            val id = LightningCodecs.u64(input)
            val amount = MilliSatoshi(LightningCodecs.u64(input))
            val paymentHash = ByteVector32(LightningCodecs.bytes(input, 32))
            val expiry = CltvExpiry(LightningCodecs.u32(input).toLong())
            val onion = OnionRoutingPacketSerializer(OnionRoutingPacket.PaymentPacketLength).read(input)
            val tlvStream = TlvStreamSerializer(false, readers).read(input)
            return UpdateAddHtlc(channelId, id, amount, paymentHash, expiry, onion, tlvStream)
        }

        operator fun invoke(
            channelId: ByteVector32,
            id: Long,
            amountMsat: MilliSatoshi,
            paymentHash: ByteVector32,
            cltvExpiry: CltvExpiry,
            onionRoutingPacket: OnionRoutingPacket,
            pathKey: PublicKey?,
            fundingFee: LiquidityAds.FundingFee?
        ): UpdateAddHtlc {
            val tlvs = setOfNotNull(
                pathKey?.let { UpdateAddHtlcTlv.PathKey(it) },
                fundingFee?.let { UpdateAddHtlcTlv.FundingFeeTlv(it) }
            )
            return UpdateAddHtlc(channelId, id, amountMsat, paymentHash, cltvExpiry, onionRoutingPacket, TlvStream(tlvs))
        }
    }
}

data class UpdateFulfillHtlc(
    override val channelId: ByteVector32,
    override val id: Long,
    val paymentPreimage: ByteVector32
) : HtlcMessage, HtlcSettlementMessage, HasChannelId {
    override val type: Long get() = UpdateFulfillHtlc.type

    override fun write(out: Output) {
        LightningCodecs.writeBytes(channelId, out)
        LightningCodecs.writeU64(id, out)
        LightningCodecs.writeBytes(paymentPreimage, out)
    }

    companion object : LightningMessageReader<UpdateFulfillHtlc> {
        const val type: Long = 130

        override fun read(input: Input): UpdateFulfillHtlc {
            return UpdateFulfillHtlc(
                ByteVector32(LightningCodecs.bytes(input, 32)),
                LightningCodecs.u64(input),
                ByteVector32(LightningCodecs.bytes(input, 32))
            )
        }
    }
}

data class UpdateFailHtlc(
    override val channelId: ByteVector32,
    override val id: Long,
    val reason: ByteVector
) : HtlcMessage, HtlcSettlementMessage, HasChannelId {
    override val type: Long get() = UpdateFailHtlc.type

    override fun write(out: Output) {
        LightningCodecs.writeBytes(channelId, out)
        LightningCodecs.writeU64(id, out)
        LightningCodecs.writeU16(reason.size(), out)
        LightningCodecs.writeBytes(reason, out)
    }

    companion object : LightningMessageReader<UpdateFailHtlc> {
        const val type: Long = 131

        override fun read(input: Input): UpdateFailHtlc {
            return UpdateFailHtlc(
                ByteVector32(LightningCodecs.bytes(input, 32)),
                LightningCodecs.u64(input),
                ByteVector(LightningCodecs.bytes(input, LightningCodecs.u16(input)))
            )
        }
    }
}

data class UpdateFailMalformedHtlc(
    override val channelId: ByteVector32,
    override val id: Long,
    val onionHash: ByteVector32,
    val failureCode: Int
) : HtlcMessage, HtlcSettlementMessage, HasChannelId {
    override val type: Long get() = UpdateFailMalformedHtlc.type

    override fun write(out: Output) {
        LightningCodecs.writeBytes(channelId, out)
        LightningCodecs.writeU64(id, out)
        LightningCodecs.writeBytes(onionHash, out)
        LightningCodecs.writeU16(failureCode, out)
    }

    companion object : LightningMessageReader<UpdateFailMalformedHtlc> {
        const val type: Long = 135

        override fun read(input: Input): UpdateFailMalformedHtlc {
            return UpdateFailMalformedHtlc(
                ByteVector32(LightningCodecs.bytes(input, 32)),
                LightningCodecs.u64(input),
                ByteVector32(LightningCodecs.bytes(input, 32)),
                LightningCodecs.u16(input)
            )
        }
    }
}

/**
 * [CommitSig] can either be sent individually or as part of a batch. When sent in a batch (which happens when there
 * are pending splice transactions), we treat the whole batch as a single lightning message and group them on the wire.
 */
sealed class CommitSigs : HtlcMessage, HasChannelId, RequirePeerStorageStore {
    companion object {
        fun fromSigs(sigs: List<CommitSig>): CommitSigs = if (sigs.size == 1) sigs.first() else CommitSigBatch(sigs)
    }
}

data class CommitSig(
    override val channelId: ByteVector32,
    val signature: ChannelSpendSignature.IndividualSignature,
    val htlcSignatures: List<ByteVector64>,
    val tlvStream: TlvStream<CommitSigTlv> = TlvStream.empty()
) : CommitSigs() {

    constructor(channelId: ByteVector32, fundingTxId: TxId, signature: ChannelSpendSignature, htlcSignatures: List<ByteVector64>) : this(
        channelId,
        when (signature) {
            is ChannelSpendSignature.IndividualSignature -> signature
            is ChannelSpendSignature.PartialSignatureWithNonce -> ChannelSpendSignature.IndividualSignature(ByteVector64.Zeroes)
        },
        htlcSignatures,
        TlvStream(
            setOfNotNull(
                CommitSigTlv.FundingTx(fundingTxId),
                when (signature) {
                    is ChannelSpendSignature.PartialSignatureWithNonce -> CommitSigTlv.PartialSignatureWithNonce(signature)
                    is ChannelSpendSignature.IndividualSignature -> null
                }
            )
        )
    )

    override val type: Long get() = CommitSig.type

    val partialSignature: ChannelSpendSignature.PartialSignatureWithNonce? = tlvStream.get<CommitSigTlv.PartialSignatureWithNonce>()?.psig
    val fundingTxId: TxId? = tlvStream.get<CommitSigTlv.FundingTx>()?.txId

    fun signatureFor(commitmentFormat: Transactions.CommitmentFormat): ChannelSpendSignature? = when (commitmentFormat) {
        Transactions.CommitmentFormat.AnchorOutputs -> signature
        Transactions.CommitmentFormat.SimpleTaprootChannels -> partialSignature
    }

    override fun write(out: Output) {
        LightningCodecs.writeBytes(channelId, out)
        LightningCodecs.writeBytes(signature.sig, out)
        LightningCodecs.writeU16(htlcSignatures.size, out)
        htlcSignatures.forEach { LightningCodecs.writeBytes(it, out) }
        TlvStreamSerializer(false, readers).write(tlvStream, out)
    }

    companion object : LightningMessageReader<CommitSig> {
        const val type: Long = 132

        @Suppress("UNCHECKED_CAST")
        val readers = mapOf(
            CommitSigTlv.FundingTx.tag to CommitSigTlv.FundingTx.Companion as TlvValueReader<CommitSigTlv>,
            CommitSigTlv.PartialSignatureWithNonce.tag to CommitSigTlv.PartialSignatureWithNonce.Companion as TlvValueReader<CommitSigTlv>,
        )

        override fun read(input: Input): CommitSig {
            val channelId = ByteVector32(LightningCodecs.bytes(input, 32))
            val sig = ChannelSpendSignature.IndividualSignature(ByteVector64(LightningCodecs.bytes(input, 64)))
            val numHtlcs = LightningCodecs.u16(input)
            val htlcSigs = ArrayList<ByteVector64>(numHtlcs)
            for (i in 1..numHtlcs) {
                htlcSigs += ByteVector64(LightningCodecs.bytes(input, 64))
            }
            return CommitSig(channelId, sig, htlcSigs.toList(), TlvStreamSerializer(false, readers).read(input))
        }
    }
}

data class CommitSigBatch(val messages: List<CommitSig>) : CommitSigs() {
    // The read/write functions and the type field are meant for individual lightning messages.
    // While we treat a commit_sig batch as one logical message, we will actually encode each messages individually.
    // That's why the read/write functions aren't implemented.
    override val type: Long get() = 0
    override val channelId: ByteVector32 = messages.first().channelId
    val batchSize: Int = messages.size

    override fun write(out: Output) = error("cannot write commit_sig batch: each message must be written individually")

    companion object : LightningMessageReader<CommitSigBatch> {
        override fun read(input: Input): CommitSigBatch = error("cannot read commit_sig batch: each message must be read individually")
    }
}

data class RevokeAndAck(
    override val channelId: ByteVector32,
    val perCommitmentSecret: PrivateKey,
    val nextPerCommitmentPoint: PublicKey,
    val tlvStream: TlvStream<RevokeAndAckTlv> = TlvStream.empty()
) : HtlcMessage, HasChannelId, RequirePeerStorageStore {

    constructor(channelId: ByteVector32, perCommitmentSecret: PrivateKey, nextPerCommitmentPoint: PublicKey, nextCommitNonces: List<Pair<TxId, IndividualNonce>>) : this(
        channelId,
        perCommitmentSecret,
        nextPerCommitmentPoint,
        TlvStream(
            setOfNotNull(
                if (nextCommitNonces.isNotEmpty()) RevokeAndAckTlv.NextLocalNonces(nextCommitNonces) else null
            )
        )
    )

    val nextCommitNonces: Map<TxId, IndividualNonce> = tlvStream.get<RevokeAndAckTlv.NextLocalNonces>()?.nonces?.toMap() ?: mapOf()

    override val type: Long get() = RevokeAndAck.type

    override fun write(out: Output) {
        LightningCodecs.writeBytes(channelId, out)
        LightningCodecs.writeBytes(perCommitmentSecret.value, out)
        LightningCodecs.writeBytes(nextPerCommitmentPoint.value, out)
        TlvStreamSerializer(false, readers).write(tlvStream, out)
    }

    companion object : LightningMessageReader<RevokeAndAck> {
        const val type: Long = 133

        @Suppress("UNCHECKED_CAST")
        val readers = mapOf(
            RevokeAndAckTlv.NextLocalNonces.tag to RevokeAndAckTlv.NextLocalNonces.Companion as TlvValueReader<RevokeAndAckTlv>
        )

        override fun read(input: Input): RevokeAndAck {
            return RevokeAndAck(
                ByteVector32(LightningCodecs.bytes(input, 32)),
                PrivateKey(LightningCodecs.bytes(input, 32)),
                PublicKey(LightningCodecs.bytes(input, 33)),
                TlvStreamSerializer(false, readers).read(input)
            )
        }
    }
}

data class UpdateFee(
    override val channelId: ByteVector32,
    val feeratePerKw: FeeratePerKw
) : ChannelMessage, UpdateMessage, HasChannelId {
    override val type: Long get() = UpdateFee.type

    override fun write(out: Output) {
        LightningCodecs.writeBytes(channelId, out)
        LightningCodecs.writeU32(feeratePerKw.feerate.toLong().toInt(), out)
    }

    companion object : LightningMessageReader<UpdateFee> {
        const val type: Long = 134

        override fun read(input: Input): UpdateFee {
            return UpdateFee(
                ByteVector32(LightningCodecs.bytes(input, 32)),
                FeeratePerKw(LightningCodecs.u32(input).toLong().sat)
            )
        }
    }
}

data class ChannelReestablish(
    override val channelId: ByteVector32,
    val nextLocalCommitmentNumber: Long,
    val nextRemoteRevocationNumber: Long,
    val yourLastCommitmentSecret: PrivateKey,
    val myCurrentPerCommitmentPoint: PublicKey,
    val tlvStream: TlvStream<ChannelReestablishTlv> = TlvStream.empty()
) : HasChannelId {

    constructor(
        channelId: ByteVector32,
        nextLocalCommitmentNumber: Long,
        nextRemoteRevocationNumber: Long,
        yourLastCommitmentSecret: PrivateKey,
        myCurrentPerCommitmentPoint: PublicKey,
        nextCommitNonces: List<Pair<TxId, IndividualNonce>>,
        nextFundingTxId: TxId? = null,
        retransmitCommitSig: Boolean = false,
        currentFundingLocked: TxId? = null,
        currentCommitNonce: IndividualNonce? = null
    ) : this(
        channelId = channelId,
        nextLocalCommitmentNumber = nextLocalCommitmentNumber,
        nextRemoteRevocationNumber = nextRemoteRevocationNumber,
        yourLastCommitmentSecret = yourLastCommitmentSecret,
        myCurrentPerCommitmentPoint = myCurrentPerCommitmentPoint,
        tlvStream = TlvStream(
            setOfNotNull(
                nextFundingTxId?.let { ChannelReestablishTlv.NextFunding(it, retransmitCommitSig) },
                currentFundingLocked?.let { ChannelReestablishTlv.MyCurrentFundingLocked(it, retransmitAnnSigs = false) },
                if (nextCommitNonces.isNotEmpty()) ChannelReestablishTlv.NextLocalNonces(nextCommitNonces) else null,
                currentCommitNonce?.let { ChannelReestablishTlv.CurrentCommitNonce(it) },
            )
        )
    )

    override val type: Long get() = ChannelReestablish.type

    val nextFundingTxId: TxId? = tlvStream.get<ChannelReestablishTlv.NextFunding>()?.txId
    val retransmitInteractiveTxCommitSig: Boolean = tlvStream.get<ChannelReestablishTlv.NextFunding>()?.retransmitCommitSig ?: false
    val myCurrentFundingLocked: TxId? = tlvStream.get<ChannelReestablishTlv.MyCurrentFundingLocked>()?.txId
    val nextCommitNonces: Map<TxId, IndividualNonce> = tlvStream.get<ChannelReestablishTlv.NextLocalNonces>()?.nonces?.toMap() ?: mapOf()
    val currentCommitNonce: IndividualNonce? = tlvStream.get<ChannelReestablishTlv.CurrentCommitNonce>()?.nonce

    override fun write(out: Output) {
        LightningCodecs.writeBytes(channelId, out)
        LightningCodecs.writeU64(nextLocalCommitmentNumber, out)
        LightningCodecs.writeU64(nextRemoteRevocationNumber, out)
        LightningCodecs.writeBytes(yourLastCommitmentSecret.value, out)
        LightningCodecs.writeBytes(myCurrentPerCommitmentPoint.value, out)
        TlvStreamSerializer(false, readers).write(tlvStream, out)
    }

    companion object : LightningMessageReader<ChannelReestablish> {
        const val type: Long = 136

        @Suppress("UNCHECKED_CAST")
        val readers = mapOf(
            ChannelReestablishTlv.NextFunding.tag to ChannelReestablishTlv.NextFunding.Companion as TlvValueReader<ChannelReestablishTlv>,
            ChannelReestablishTlv.MyCurrentFundingLocked.tag to ChannelReestablishTlv.MyCurrentFundingLocked.Companion as TlvValueReader<ChannelReestablishTlv>,
            ChannelReestablishTlv.NextLocalNonces.tag to ChannelReestablishTlv.NextLocalNonces.Companion as TlvValueReader<ChannelReestablishTlv>,
            ChannelReestablishTlv.CurrentCommitNonce.tag to ChannelReestablishTlv.CurrentCommitNonce.Companion as TlvValueReader<ChannelReestablishTlv>,
        )

        override fun read(input: Input): ChannelReestablish {
            return ChannelReestablish(
                ByteVector32(LightningCodecs.bytes(input, 32)),
                LightningCodecs.u64(input),
                LightningCodecs.u64(input),
                PrivateKey(LightningCodecs.bytes(input, 32)),
                PublicKey(LightningCodecs.bytes(input, 33)),
                TlvStreamSerializer(false, readers).read(input)
            )
        }
    }
}

data class AnnouncementSignatures(
    override val channelId: ByteVector32,
    val shortChannelId: ShortChannelId,
    val nodeSignature: ByteVector64,
    val bitcoinSignature: ByteVector64
) : RoutingMessage, HasChannelId {
    override val type: Long get() = AnnouncementSignatures.type

    override fun write(out: Output) {
        LightningCodecs.writeBytes(channelId, out)
        LightningCodecs.writeU64(shortChannelId.toLong(), out)
        LightningCodecs.writeBytes(nodeSignature, out)
        LightningCodecs.writeBytes(bitcoinSignature, out)
    }

    companion object : LightningMessageReader<AnnouncementSignatures> {
        const val type: Long = 259

        override fun read(input: Input): AnnouncementSignatures {
            return AnnouncementSignatures(
                ByteVector32(LightningCodecs.bytes(input, 32)),
                ShortChannelId(LightningCodecs.u64(input)),
                ByteVector64(LightningCodecs.bytes(input, 64)),
                ByteVector64(LightningCodecs.bytes(input, 64))
            )
        }
    }
}

data class ChannelAnnouncement(
    val nodeSignature1: ByteVector64,
    val nodeSignature2: ByteVector64,
    val bitcoinSignature1: ByteVector64,
    val bitcoinSignature2: ByteVector64,
    val features: Features,
    override val chainHash: BlockHash,
    val shortChannelId: ShortChannelId,
    val nodeId1: PublicKey,
    val nodeId2: PublicKey,
    val bitcoinKey1: PublicKey,
    val bitcoinKey2: PublicKey,
    val unknownFields: ByteVector = ByteVector.empty
) : AnnouncementMessage, HasChainHash {
    override val type: Long get() = ChannelAnnouncement.type

    override fun write(out: Output) {
        LightningCodecs.writeBytes(nodeSignature1, out)
        LightningCodecs.writeBytes(nodeSignature2, out)
        LightningCodecs.writeBytes(bitcoinSignature1, out)
        LightningCodecs.writeBytes(bitcoinSignature2, out)
        val featureBytes = features.toByteArray()
        LightningCodecs.writeU16(featureBytes.size, out)
        LightningCodecs.writeBytes(featureBytes, out)
        LightningCodecs.writeBytes(chainHash.value, out)
        LightningCodecs.writeU64(shortChannelId.toLong(), out)
        LightningCodecs.writeBytes(nodeId1.value, out)
        LightningCodecs.writeBytes(nodeId2.value, out)
        LightningCodecs.writeBytes(bitcoinKey1.value, out)
        LightningCodecs.writeBytes(bitcoinKey2.value, out)
        LightningCodecs.writeBytes(unknownFields, out)
    }

    companion object : LightningMessageReader<ChannelAnnouncement> {
        const val type: Long = 256

        override fun read(input: Input): ChannelAnnouncement {
            val nodeSignature1 = LightningCodecs.bytes(input, 64).toByteVector64()
            val nodeSignature2 = LightningCodecs.bytes(input, 64).toByteVector64()
            val bitcoinSignature1 = LightningCodecs.bytes(input, 64).toByteVector64()
            val bitcoinSignature2 = LightningCodecs.bytes(input, 64).toByteVector64()
            val featureBytes = LightningCodecs.bytes(input, LightningCodecs.u16(input))
            val chainHash = BlockHash(LightningCodecs.bytes(input, 32))
            val shortChannelId = ShortChannelId(LightningCodecs.u64(input))
            val nodeId1 = PublicKey(LightningCodecs.bytes(input, 33))
            val nodeId2 = PublicKey(LightningCodecs.bytes(input, 33))
            val bitcoinKey1 = PublicKey(LightningCodecs.bytes(input, 33))
            val bitcoinKey2 = PublicKey(LightningCodecs.bytes(input, 33))
            val unknownBytes = if (input.availableBytes > 0) LightningCodecs.bytes(input, input.availableBytes).toByteVector() else ByteVector.empty
            return ChannelAnnouncement(
                nodeSignature1,
                nodeSignature2,
                bitcoinSignature1,
                bitcoinSignature2,
                Features(featureBytes),
                chainHash,
                shortChannelId,
                nodeId1,
                nodeId2,
                bitcoinKey1,
                bitcoinKey2,
                unknownBytes
            )
        }
    }
}

data class ChannelUpdate(
    val signature: ByteVector64,
    override val chainHash: BlockHash,
    val shortChannelId: ShortChannelId,
    override val timestampSeconds: Long,
    val messageFlags: Byte,
    val channelFlags: Byte,
    val cltvExpiryDelta: CltvExpiryDelta,
    val htlcMinimumMsat: MilliSatoshi,
    val feeBaseMsat: MilliSatoshi,
    val feeProportionalMillionths: Long,
    val htlcMaximumMsat: MilliSatoshi?,
    val unknownFields: ByteVector = ByteVector.empty
) : AnnouncementMessage, HasTimestamp, HasChainHash {
    init {
        require(((messageFlags.toInt() and 1) != 0) == (htlcMaximumMsat != null)) { "htlcMaximumMsat is not consistent with messageFlags" }
    }

    override val type: Long get() = ChannelUpdate.type

    /** BOLT 7: The creating node [...] MUST set the direction bit of flags to 0 if the creating node is node-id-1 in that message, otherwise 1. */
    fun isNode1(): Boolean = (channelFlags.toInt() and 1) == 0

    /** BOLT 7: A node MAY create and send a channel_update with the disable bit set to signal the temporary unavailability of a channel */
    fun isEnabled(): Boolean = (channelFlags.toInt() and 2) == 0

    fun isRemote(localNodeId: PublicKey, remoteNodeId: PublicKey): Boolean = isNode1() != Announcements.isNode1(localNodeId, remoteNodeId)

    override fun write(out: Output) {
        LightningCodecs.writeBytes(signature, out)
        LightningCodecs.writeBytes(chainHash.value, out)
        LightningCodecs.writeU64(shortChannelId.toLong(), out)
        LightningCodecs.writeU32(timestampSeconds.toInt(), out)
        LightningCodecs.writeByte(messageFlags.toInt(), out)
        LightningCodecs.writeByte(channelFlags.toInt(), out)
        LightningCodecs.writeU16(cltvExpiryDelta.toInt(), out)
        LightningCodecs.writeU64(htlcMinimumMsat.toLong(), out)
        LightningCodecs.writeU32(feeBaseMsat.toLong().toInt(), out)
        LightningCodecs.writeU32(feeProportionalMillionths.toInt(), out)
        if (htlcMaximumMsat != null) {
            LightningCodecs.writeU64(htlcMaximumMsat.toLong(), out)
        }
        LightningCodecs.writeBytes(unknownFields, out)
    }

    companion object : LightningMessageReader<ChannelUpdate> {
        const val type: Long = 258

        override fun read(input: Input): ChannelUpdate {
            val signature = ByteVector64(LightningCodecs.bytes(input, 64))
            val chainHash = BlockHash(LightningCodecs.bytes(input, 32))
            val shortChannelId = ShortChannelId(LightningCodecs.u64(input))
            val timestampSeconds = LightningCodecs.u32(input).toLong()
            val messageFlags = LightningCodecs.byte(input).toByte()
            val channelFlags = LightningCodecs.byte(input).toByte()
            val cltvExpiryDelta = CltvExpiryDelta(LightningCodecs.u16(input))
            val htlcMinimumMsat = MilliSatoshi(LightningCodecs.u64(input))
            val feeBaseMsat = MilliSatoshi(LightningCodecs.u32(input).toLong())
            val feeProportionalMillionths = LightningCodecs.u32(input).toLong()
            val htlcMaximumMsat = if ((messageFlags.toInt() and 1) != 0) MilliSatoshi(LightningCodecs.u64(input)) else null
            val unknownBytes = if (input.availableBytes > 0) LightningCodecs.bytes(input, input.availableBytes).toByteVector() else ByteVector.empty
            return ChannelUpdate(
                signature,
                chainHash,
                shortChannelId,
                timestampSeconds,
                messageFlags,
                channelFlags,
                cltvExpiryDelta,
                htlcMinimumMsat,
                feeBaseMsat,
                feeProportionalMillionths,
                htlcMaximumMsat,
                unknownBytes
            )
        }
    }
}

data class Shutdown(
    override val channelId: ByteVector32,
    val scriptPubKey: ByteVector,
    val tlvStream: TlvStream<ShutdownTlv> = TlvStream.empty()
) : ChannelMessage, HasChannelId, RequirePeerStorageStore, ForbiddenMessageDuringSplice {

    constructor(channelId: ByteVector32, scriptPubKey: ByteVector, localNonce: IndividualNonce) : this(channelId, scriptPubKey, TlvStream(ShutdownTlv.ShutdownNonce(localNonce)))

    override val type: Long get() = Shutdown.type
    val closeeNonce: IndividualNonce? = tlvStream.get<ShutdownTlv.ShutdownNonce>()?.nonce

    override fun write(out: Output) {
        LightningCodecs.writeBytes(channelId, out)
        LightningCodecs.writeU16(scriptPubKey.size(), out)
        LightningCodecs.writeBytes(scriptPubKey, out)
        TlvStreamSerializer(false, readers).write(tlvStream, out)
    }

    companion object : LightningMessageReader<Shutdown> {
        const val type: Long = 38

        @Suppress("UNCHECKED_CAST")
        val readers: Map<Long, TlvValueReader<ShutdownTlv>> = mapOf(
            ShutdownTlv.ShutdownNonce.tag to ShutdownTlv.ShutdownNonce.Companion as TlvValueReader<ShutdownTlv>
        )

        override fun read(input: Input): Shutdown {
            return Shutdown(
                ByteVector32(LightningCodecs.bytes(input, 32)),
                ByteVector(LightningCodecs.bytes(input, LightningCodecs.u16(input))),
                TlvStreamSerializer(false, readers).read(input)
            )
        }
    }
}

data class ClosingSigned(
    override val channelId: ByteVector32,
    val feeSatoshis: Satoshi,
    val signature: ByteVector64,
    val tlvStream: TlvStream<ClosingSignedTlv> = TlvStream.empty()
) : ChannelMessage, HasChannelId, RequirePeerStorageStore {
    override val type: Long get() = ClosingSigned.type

    override fun write(out: Output) {
        LightningCodecs.writeBytes(channelId, out)
        LightningCodecs.writeU64(feeSatoshis.toLong(), out)
        LightningCodecs.writeBytes(signature, out)
        TlvStreamSerializer(false, readers).write(tlvStream, out)
    }

    companion object : LightningMessageReader<ClosingSigned> {
        const val type: Long = 39

        @Suppress("UNCHECKED_CAST")
        val readers = mapOf(
            ClosingSignedTlv.FeeRange.tag to ClosingSignedTlv.FeeRange.Companion as TlvValueReader<ClosingSignedTlv>,
        )

        override fun read(input: Input): ClosingSigned {
            return ClosingSigned(
                ByteVector32(LightningCodecs.bytes(input, 32)),
                Satoshi(LightningCodecs.u64(input)),
                ByteVector64(LightningCodecs.bytes(input, 64)),
                TlvStreamSerializer(false, readers).read(input)
            )
        }
    }
}

data class ClosingComplete(
    override val channelId: ByteVector32,
    val closerScriptPubKey: ByteVector,
    val closeeScriptPubKey: ByteVector,
    val fees: Satoshi,
    val lockTime: Long,
    val tlvStream: TlvStream<ClosingCompleteTlv> = TlvStream.empty()
) : ChannelMessage, HasChannelId, RequirePeerStorageStore {
    override val type: Long get() = ClosingComplete.type

    val closerOutputOnlySig: ByteVector64? = tlvStream.get<ClosingCompleteTlv.CloserOutputOnly>()?.sig
    val closeeOutputOnlySig: ByteVector64? = tlvStream.get<ClosingCompleteTlv.CloseeOutputOnly>()?.sig
    val closerAndCloseeOutputsSig: ByteVector64? = tlvStream.get<ClosingCompleteTlv.CloserAndCloseeOutputs>()?.sig
    val closerOutputOnlyPartialSig: ChannelSpendSignature.PartialSignatureWithNonce? = tlvStream.get<ClosingCompleteTlv.CloserOutputOnlyPartialSignature>()?.psig
    val closeeOutputOnlyPartialSig: ChannelSpendSignature.PartialSignatureWithNonce? = tlvStream.get<ClosingCompleteTlv.CloseeOutputOnlyPartialSignature>()?.psig
    val closerAndCloseeOutputsPartialSig: ChannelSpendSignature.PartialSignatureWithNonce? = tlvStream.get<ClosingCompleteTlv.CloserAndCloseeOutputsPartialSignature>()?.psig

    override fun write(out: Output) {
        LightningCodecs.writeBytes(channelId, out)
        LightningCodecs.writeU16(closerScriptPubKey.size(), out)
        LightningCodecs.writeBytes(closerScriptPubKey, out)
        LightningCodecs.writeU16(closeeScriptPubKey.size(), out)
        LightningCodecs.writeBytes(closeeScriptPubKey, out)
        LightningCodecs.writeU64(fees.toLong(), out)
        LightningCodecs.writeU32(lockTime.toInt(), out)
        TlvStreamSerializer(false, readers).write(tlvStream, out)
    }

    companion object : LightningMessageReader<ClosingComplete> {
        const val type: Long = 40

        @Suppress("UNCHECKED_CAST")
        val readers = mapOf(
            ClosingCompleteTlv.CloserOutputOnly.tag to ClosingCompleteTlv.CloserOutputOnly.Companion as TlvValueReader<ClosingCompleteTlv>,
            ClosingCompleteTlv.CloseeOutputOnly.tag to ClosingCompleteTlv.CloseeOutputOnly.Companion as TlvValueReader<ClosingCompleteTlv>,
            ClosingCompleteTlv.CloserAndCloseeOutputs.tag to ClosingCompleteTlv.CloserAndCloseeOutputs.Companion as TlvValueReader<ClosingCompleteTlv>,
            ClosingCompleteTlv.CloserOutputOnlyPartialSignature.tag to ClosingCompleteTlv.CloserOutputOnlyPartialSignature.Companion as TlvValueReader<ClosingCompleteTlv>,
            ClosingCompleteTlv.CloseeOutputOnlyPartialSignature.tag to ClosingCompleteTlv.CloseeOutputOnlyPartialSignature.Companion as TlvValueReader<ClosingCompleteTlv>,
            ClosingCompleteTlv.CloserAndCloseeOutputsPartialSignature.tag to ClosingCompleteTlv.CloserAndCloseeOutputsPartialSignature.Companion as TlvValueReader<ClosingCompleteTlv>,
        )

        override fun read(input: Input): ClosingComplete {
            return ClosingComplete(
                LightningCodecs.bytes(input, 32).byteVector32(),
                LightningCodecs.bytes(input, LightningCodecs.u16(input)).byteVector(),
                LightningCodecs.bytes(input, LightningCodecs.u16(input)).byteVector(),
                LightningCodecs.u64(input).sat,
                LightningCodecs.u32(input).toLong(),
                TlvStreamSerializer(false, readers).read(input)
            )
        }
    }
}

data class ClosingSig(
    override val channelId: ByteVector32,
    val closerScriptPubKey: ByteVector,
    val closeeScriptPubKey: ByteVector,
    val fees: Satoshi,
    val lockTime: Long,
    val tlvStream: TlvStream<ClosingSigTlv> = TlvStream.empty()
) : ChannelMessage, HasChannelId, RequirePeerStorageStore {
    override val type: Long get() = ClosingSig.type

    val closerOutputOnlySig: ByteVector64? = tlvStream.get<ClosingSigTlv.CloserOutputOnly>()?.sig
    val closeeOutputOnlySig: ByteVector64? = tlvStream.get<ClosingSigTlv.CloseeOutputOnly>()?.sig
    val closerAndCloseeOutputsSig: ByteVector64? = tlvStream.get<ClosingSigTlv.CloserAndCloseeOutputs>()?.sig
    val closerOutputOnlyPartialSig: ByteVector32? = tlvStream.get<ClosingSigTlv.CloserOutputOnlyPartialSignature>()?.psig
    val closeeOutputOnlyPartialSig: ByteVector32? = tlvStream.get<ClosingSigTlv.CloseeOutputOnlyPartialSignature>()?.psig
    val closerAndCloseeOutputsPartialSig: ByteVector32? = tlvStream.get<ClosingSigTlv.CloserAndCloseeOutputsPartialSignature>()?.psig
    val nextCloseeNonce: IndividualNonce? = tlvStream.get<ClosingSigTlv.NextCloseeNonce>()?.nonce

    override fun write(out: Output) {
        LightningCodecs.writeBytes(channelId, out)
        LightningCodecs.writeU16(closerScriptPubKey.size(), out)
        LightningCodecs.writeBytes(closerScriptPubKey, out)
        LightningCodecs.writeU16(closeeScriptPubKey.size(), out)
        LightningCodecs.writeBytes(closeeScriptPubKey, out)
        LightningCodecs.writeU64(fees.toLong(), out)
        LightningCodecs.writeU32(lockTime.toInt(), out)
        TlvStreamSerializer(false, readers).write(tlvStream, out)
    }

    companion object : LightningMessageReader<ClosingSig> {
        const val type: Long = 41

        @Suppress("UNCHECKED_CAST")
        val readers = mapOf(
            ClosingSigTlv.CloserOutputOnly.tag to ClosingSigTlv.CloserOutputOnly.Companion as TlvValueReader<ClosingSigTlv>,
            ClosingSigTlv.CloseeOutputOnly.tag to ClosingSigTlv.CloseeOutputOnly.Companion as TlvValueReader<ClosingSigTlv>,
            ClosingSigTlv.CloserAndCloseeOutputs.tag to ClosingSigTlv.CloserAndCloseeOutputs.Companion as TlvValueReader<ClosingSigTlv>,
            ClosingSigTlv.CloserOutputOnlyPartialSignature.tag to ClosingSigTlv.CloserOutputOnlyPartialSignature.Companion as TlvValueReader<ClosingSigTlv>,
            ClosingSigTlv.CloseeOutputOnlyPartialSignature.tag to ClosingSigTlv.CloseeOutputOnlyPartialSignature.Companion as TlvValueReader<ClosingSigTlv>,
            ClosingSigTlv.CloserAndCloseeOutputsPartialSignature.tag to ClosingSigTlv.CloserAndCloseeOutputsPartialSignature.Companion as TlvValueReader<ClosingSigTlv>,
            ClosingSigTlv.NextCloseeNonce.tag to ClosingSigTlv.NextCloseeNonce.Companion as TlvValueReader<ClosingSigTlv>,
        )

        override fun read(input: Input): ClosingSig {
            return ClosingSig(
                LightningCodecs.bytes(input, 32).byteVector32(),
                LightningCodecs.bytes(input, LightningCodecs.u16(input)).byteVector(),
                LightningCodecs.bytes(input, LightningCodecs.u16(input)).byteVector(),
                LightningCodecs.u64(input).sat,
                LightningCodecs.u32(input).toLong(),
                TlvStreamSerializer(false, readers).read(input)
            )
        }
    }
}

data class OnionMessage(
    val pathKey: PublicKey,
    val onionRoutingPacket: OnionRoutingPacket
) : LightningMessage {
    override val type: Long get() = OnionMessage.type

    override fun write(out: Output) {
        LightningCodecs.writeBytes(pathKey.value, out)
        LightningCodecs.writeU16(onionRoutingPacket.payload.size() + 66, out)
        OnionRoutingPacketSerializer(onionRoutingPacket.payload.size()).write(onionRoutingPacket, out)
    }

    override fun toString(): String =
        "OnionMessage(pathKey=$pathKey, onionRoutingPacket=OnionRoutingPacket(version=${onionRoutingPacket.version}, publicKey=${onionRoutingPacket.publicKey.toHex()}, payload=<${onionRoutingPacket.payload.size()} bytes>, hmac=${onionRoutingPacket.hmac.toHex()}))"

    companion object : LightningMessageReader<OnionMessage> {
        const val type: Long = 513

        override fun read(input: Input): OnionMessage {
            val pathKey = PublicKey(LightningCodecs.bytes(input, 33))
            val onion = OnionRoutingPacketSerializer(LightningCodecs.u16(input) - 66).read(input)
            return OnionMessage(pathKey, onion)
        }
    }
}

/**
 * This message is sent when an HTLC couldn't be relayed to our node because we don't have enough inbound liquidity.
 * This allows us to treat it as an incoming payment, and request on-the-fly liquidity accordingly if we wish to receive that payment.
 * If we accept the payment, we will send an [OpenDualFundedChannel] or [SpliceInit] message containing [ChannelTlv.RequestFundingTlv].
 * Our peer will then provide the requested funding liquidity and will relay the corresponding HTLC(s) afterwards.
 */
data class WillAddHtlc(
    override val chainHash: BlockHash,
    val id: ByteVector32,
    val amount: MilliSatoshi,
    val paymentHash: ByteVector32,
    val expiry: CltvExpiry,
    val finalPacket: OnionRoutingPacket,
    val tlvStream: TlvStream<WillAddHtlcTlv> = TlvStream.empty()
) : OnTheFlyFundingMessage, HasChainHash {
    override val type: Long get() = WillAddHtlc.type

    val pathKey: PublicKey? = tlvStream.get<WillAddHtlcTlv.PathKey>()?.publicKey

    override fun write(out: Output) {
        LightningCodecs.writeBytes(chainHash.value, out)
        LightningCodecs.writeBytes(id, out)
        LightningCodecs.writeU64(amount.toLong(), out)
        LightningCodecs.writeBytes(paymentHash, out)
        LightningCodecs.writeU32(expiry.toLong().toInt(), out)
        OnionRoutingPacketSerializer(OnionRoutingPacket.PaymentPacketLength).write(finalPacket, out)
        TlvStreamSerializer(false, readers).write(tlvStream, out)
    }

    companion object : LightningMessageReader<WillAddHtlc> {
        const val type: Long = 41041

        @Suppress("UNCHECKED_CAST")
        private val readers = mapOf(
            WillAddHtlcTlv.PathKey.tag to WillAddHtlcTlv.PathKey as TlvValueReader<WillAddHtlcTlv>,
        )

        override fun read(input: Input): WillAddHtlc = WillAddHtlc(
            chainHash = BlockHash(LightningCodecs.bytes(input, 32)),
            id = LightningCodecs.bytes(input, 32).byteVector32(),
            amount = LightningCodecs.u64(input).msat,
            paymentHash = LightningCodecs.bytes(input, 32).byteVector32(),
            expiry = CltvExpiry(LightningCodecs.u32(input).toLong()),
            finalPacket = OnionRoutingPacketSerializer(OnionRoutingPacket.PaymentPacketLength).read(input),
            tlvStream = TlvStreamSerializer(false, readers).read(input)
        )

        operator fun invoke(
            chainHash: BlockHash,
            id: ByteVector32,
            amount: MilliSatoshi,
            paymentHash: ByteVector32,
            cltvExpiry: CltvExpiry,
            onionRoutingPacket: OnionRoutingPacket,
            pathKey: PublicKey?
        ): WillAddHtlc {
            val tlvStream = TlvStream(setOfNotNull<WillAddHtlcTlv>(pathKey?.let { WillAddHtlcTlv.PathKey(it) }))
            return WillAddHtlc(chainHash, id, amount, paymentHash, cltvExpiry, onionRoutingPacket, tlvStream)
        }
    }
}

data class WillFailHtlc(val id: ByteVector32, val paymentHash: ByteVector32, val reason: ByteVector) : OnTheFlyFundingMessage {
    override val type: Long get() = WillFailHtlc.type

    override fun write(out: Output) {
        LightningCodecs.writeBytes(id, out)
        LightningCodecs.writeBytes(paymentHash, out)
        LightningCodecs.writeU16(reason.size(), out)
        LightningCodecs.writeBytes(reason, out)
    }

    companion object : LightningMessageReader<WillFailHtlc> {
        const val type: Long = 41042

        override fun read(input: Input): WillFailHtlc = WillFailHtlc(
            id = LightningCodecs.bytes(input, 32).byteVector32(),
            paymentHash = LightningCodecs.bytes(input, 32).byteVector32(),
            reason = LightningCodecs.bytes(input, LightningCodecs.u16(input)).byteVector()
        )
    }
}

data class WillFailMalformedHtlc(val id: ByteVector32, val paymentHash: ByteVector32, val onionHash: ByteVector32, val failureCode: Int) : OnTheFlyFundingMessage {
    override val type: Long get() = WillFailMalformedHtlc.type

    override fun write(out: Output) {
        LightningCodecs.writeBytes(id, out)
        LightningCodecs.writeBytes(paymentHash, out)
        LightningCodecs.writeBytes(onionHash, out)
        LightningCodecs.writeU16(failureCode, out)
    }

    companion object : LightningMessageReader<WillFailMalformedHtlc> {
        const val type: Long = 41043

        override fun read(input: Input): WillFailMalformedHtlc = WillFailMalformedHtlc(
            id = LightningCodecs.bytes(input, 32).byteVector32(),
            paymentHash = LightningCodecs.bytes(input, 32).byteVector32(),
            onionHash = LightningCodecs.bytes(input, 32).byteVector32(),
            failureCode = LightningCodecs.u16(input),
        )
    }
}

/**
 * This message is sent in response to an [OpenDualFundedChannel] or [SpliceInit] message containing an invalid [LiquidityAds.RequestFunding].
 * The receiver must consider the funding attempt failed when receiving this message.
 */
data class CancelOnTheFlyFunding(override val channelId: ByteVector32, val paymentHashes: List<ByteVector32>, val reason: ByteVector) : OnTheFlyFundingMessage, HasChannelId {
    constructor(channelId: ByteVector32, paymentHashes: List<ByteVector32>, message: String?) : this(channelId, paymentHashes, ByteVector(message?.encodeToByteArray() ?: ByteArray(0)))

    override val type: Long get() = CancelOnTheFlyFunding.type

    fun toAscii(): String = reason.toByteArray().decodeToString()

    override fun write(out: Output) {
        LightningCodecs.writeBytes(channelId, out)
        LightningCodecs.writeU16(paymentHashes.size, out)
        paymentHashes.forEach { LightningCodecs.writeBytes(it, out) }
        LightningCodecs.writeU16(reason.size(), out)
        LightningCodecs.writeBytes(reason, out)
    }

    companion object : LightningMessageReader<CancelOnTheFlyFunding> {
        const val type: Long = 41044

        override fun read(input: Input): CancelOnTheFlyFunding = CancelOnTheFlyFunding(
            channelId = LightningCodecs.bytes(input, 32).byteVector32(),
            paymentHashes = (0 until LightningCodecs.u16(input)).map { LightningCodecs.bytes(input, 32).byteVector32() },
            reason = LightningCodecs.bytes(input, LightningCodecs.u16(input)).byteVector()
        )
    }
}

/**
 * This message is used to reveal the preimage of a small payment for which it isn't economical to perform an on-chain
 * transaction. The amount of the payment will be added to our fee credit, which can be used when a future on-chain
 * transaction is needed. This message requires the [Feature.FundingFeeCredit] feature.
 */
data class AddFeeCredit(override val chainHash: BlockHash, val preimage: ByteVector32) : HasChainHash, OnTheFlyFundingMessage {
    override val type: Long = AddFeeCredit.type

    override fun write(out: Output) {
        LightningCodecs.writeBytes(chainHash.value, out)
        LightningCodecs.writeBytes(preimage, out)
    }

    companion object : LightningMessageReader<AddFeeCredit> {
        const val type: Long = 41045

        override fun read(input: Input): AddFeeCredit = AddFeeCredit(
            chainHash = BlockHash(LightningCodecs.bytes(input, 32)),
            preimage = LightningCodecs.bytes(input, 32).byteVector32()
        )
    }
}

/** This message contains our current fee credit: our peer is the source of truth for that value. */
data class CurrentFeeCredit(override val chainHash: BlockHash, val amount: MilliSatoshi) : HasChainHash, OnTheFlyFundingMessage {
    override val type: Long = CurrentFeeCredit.type

    override fun write(out: Output) {
        LightningCodecs.writeBytes(chainHash.value, out)
        LightningCodecs.writeU64(amount.toLong(), out)
    }

    companion object : LightningMessageReader<CurrentFeeCredit> {
        const val type: Long = 41046

        override fun read(input: Input): CurrentFeeCredit = CurrentFeeCredit(
            chainHash = BlockHash(LightningCodecs.bytes(input, 32)),
            amount = LightningCodecs.u64(input).msat,
        )
    }
}

data class FCMToken(val token: ByteVector) : LightningMessage {
    constructor(token: String) : this(ByteVector(token.encodeToByteArray()))

    override val type: Long get() = FCMToken.type

    override fun write(out: Output) {
        LightningCodecs.writeU16(token.size(), out)
        LightningCodecs.writeBytes(token, out)
    }

    fun toAscii(): String = token.toByteArray().decodeToString()

    companion object : LightningMessageReader<FCMToken> {
        const val type: Long = 35017

        override fun read(input: Input): FCMToken {
            return FCMToken(LightningCodecs.bytes(input, LightningCodecs.u16(input)).toByteVector())
        }
    }
}

object UnsetFCMToken : LightningMessage {
    override val type: Long get() = 35019
    override fun write(out: Output) {}
}

data class PhoenixAndroidLegacyInfo(
    val hasChannels: Boolean
) : LightningMessage {
    override val type: Long get() = PhoenixAndroidLegacyInfo.type

    override fun write(out: Output) {
        LightningCodecs.writeByte(if (hasChannels) 0xff else 0, out)
    }

    companion object : LightningMessageReader<PhoenixAndroidLegacyInfo> {
        const val type: Long = 35023

        override fun read(input: Input): PhoenixAndroidLegacyInfo {
            return PhoenixAndroidLegacyInfo(LightningCodecs.byte(input) != 0)
        }
    }
}

/**
 * A message to request a BIP-353's compliant DNS address from our peer. The peer may not respond, e.g. if there are no channels.
 *
 * @param languageSubtag IETF BCP 47 language tag (en, fr, de, es, ...) to indicate preference for the words that make up the address
 */
data class DNSAddressRequest(override val chainHash: BlockHash, val offer: OfferTypes.Offer, val languageSubtag: String) : LightningMessage, HasChainHash {

    override val type: Long get() = DNSAddressRequest.type

    override fun write(out: Output) {
        LightningCodecs.writeBytes(chainHash.value, out)
        val serializedOffer = OfferTypes.Offer.tlvSerializer.write(offer.records)
        LightningCodecs.writeU16(serializedOffer.size, out)
        LightningCodecs.writeBytes(serializedOffer, out)
        LightningCodecs.writeU16(languageSubtag.length, out)
        LightningCodecs.writeBytes(languageSubtag.toByteArray(charset = Charsets.UTF_8), out)
    }

    companion object : LightningMessageReader<DNSAddressRequest> {
        const val type: Long = 35025

        override fun read(input: Input): DNSAddressRequest {
            return DNSAddressRequest(
                chainHash = BlockHash(LightningCodecs.bytes(input, 32)),
                offer = OfferTypes.Offer(OfferTypes.Offer.tlvSerializer.read(LightningCodecs.bytes(input, LightningCodecs.u16(input)))),
                languageSubtag = LightningCodecs.bytes(input, LightningCodecs.u16(input)).decodeToString()
            )
        }
    }
}

data class DNSAddressResponse(override val chainHash: BlockHash, val address: String) : LightningMessage, HasChainHash {

    override val type: Long get() = DNSAddressResponse.type

    override fun write(out: Output) {
        LightningCodecs.writeBytes(chainHash.value, out)
        LightningCodecs.writeU16(address.length, out)
        LightningCodecs.writeBytes(address.toByteArray(charset = Charsets.UTF_8), out)
    }

    companion object : LightningMessageReader<DNSAddressResponse> {
        const val type: Long = 35027

        override fun read(input: Input): DNSAddressResponse {
            return DNSAddressResponse(
                chainHash = BlockHash(LightningCodecs.bytes(input, 32)),
                address = LightningCodecs.bytes(input, LightningCodecs.u16(input)).decodeToString()
            )
        }
    }
}

/**
 * This message is sent to our peer to get a refund for swap-in inputs that it rejected. Our peer creates the refund
 * transaction and signs last, using the musig2 key path.
 *
 * @param outPoints rejected swap-in inputs that should be refunded.
 * @param scriptPubKey script to which the refund should be sent.
 * @param feerate feerate of the refund transaction.
 */
data class SwapInRefundRequest(
    override val chainHash: BlockHash,
    val outPoints: List<OutPoint>,
    val scriptPubKey: ByteVector,
    val feerate: FeeratePerKw,
    val tlvs: TlvStream<SwapInRefundRequestTlv> = TlvStream.empty()
) : LightningMessage, HasChainHash {
    constructor(chainHash: BlockHash, outPoints: List<OutPoint>, scriptPubKey: ByteVector, feerate: FeeratePerKw, swapInParams: List<TxAddInputTlv.SwapInParams>, swapInNonces: List<IndividualNonce>) : this(
        chainHash,
        outPoints,
        scriptPubKey,
        feerate,
        TlvStream(SwapInRefundRequestTlv.SwapInParams(swapInParams), SwapInRefundRequestTlv.SwapInNonces(swapInNonces))
    )

    val swapInParams: List<TxAddInputTlv.SwapInParams> = tlvs.get<SwapInRefundRequestTlv.SwapInParams>()?.params ?: listOf()
    val swapInNonces: List<IndividualNonce> = tlvs.get<SwapInRefundRequestTlv.SwapInNonces>()?.nonces ?: listOf()

    override val type: Long get() = SwapInRefundRequest.type

    override fun write(out: Output) {
        LightningCodecs.writeBytes(chainHash.value, out)
        LightningCodecs.writeU16(outPoints.size, out)
        outPoints.forEach {
            LightningCodecs.writeTxHash(it.hash, out)
            LightningCodecs.writeU32(it.index.toInt(), out)
        }
        LightningCodecs.writeU16(scriptPubKey.size(), out)
        LightningCodecs.writeBytes(scriptPubKey, out)
        LightningCodecs.writeU32(feerate.toLong().toInt(), out)
        TlvStreamSerializer(false, readers).write(tlvs, out)
    }

    companion object : LightningMessageReader<SwapInRefundRequest> {
        const val type: Long = 35029

        @Suppress("UNCHECKED_CAST")
        val readers = mapOf(
            SwapInRefundRequestTlv.SwapInParams.tag to SwapInRefundRequestTlv.SwapInParams.Companion as TlvValueReader<SwapInRefundRequestTlv>,
            SwapInRefundRequestTlv.SwapInNonces.tag to SwapInRefundRequestTlv.SwapInNonces.Companion as TlvValueReader<SwapInRefundRequestTlv>,
        )

        override fun read(input: Input): SwapInRefundRequest = SwapInRefundRequest(
            chainHash = BlockHash(LightningCodecs.bytes(input, 32)),
            outPoints = (0 until LightningCodecs.u16(input)).map { OutPoint(LightningCodecs.txHash(input), LightningCodecs.u32(input).toLong()) },
            scriptPubKey = LightningCodecs.bytes(input, LightningCodecs.u16(input)).byteVector(),
            feerate = FeeratePerKw(LightningCodecs.u32(input).toLong().sat),
            tlvs = TlvStreamSerializer(false, readers).read(input)
        )
    }
}

/** Our peer's partial signatures for each input of the refund transaction, which our peer creates as well from our request. */
data class SwapInRefundSignatures(override val chainHash: BlockHash, val txId: TxId, val tlvs: TlvStream<SwapInRefundSignaturesTlv> = TlvStream.empty()) : LightningMessage, HasChainHash {
    constructor(chainHash: BlockHash, txId: TxId, swapInServerPartialSigs: List<TxSignaturesTlv.PartialSignature>) : this(
        chainHash,
        txId,
        TlvStream(SwapInRefundSignaturesTlv.SwapInServerPartialSigs(swapInServerPartialSigs))
    )

    val swapInServerPartialSigs: List<TxSignaturesTlv.PartialSignature> = tlvs.get<SwapInRefundSignaturesTlv.SwapInServerPartialSigs>()?.psigs ?: listOf()

    override val type: Long get() = SwapInRefundSignatures.type

    override fun write(out: Output) {
        LightningCodecs.writeBytes(chainHash.value, out)
        LightningCodecs.writeTxHash(TxHash(txId), out)
        TlvStreamSerializer(false, readers).write(tlvs, out)
    }

    companion object : LightningMessageReader<SwapInRefundSignatures> {
        const val type: Long = 35031

        @Suppress("UNCHECKED_CAST")
        val readers = mapOf(
            SwapInRefundSignaturesTlv.SwapInServerPartialSigs.tag to SwapInRefundSignaturesTlv.SwapInServerPartialSigs.Companion as TlvValueReader<SwapInRefundSignaturesTlv>,
        )

        override fun read(input: Input): SwapInRefundSignatures = SwapInRefundSignatures(
            chainHash = BlockHash(LightningCodecs.bytes(input, 32)),
            txId = TxId(LightningCodecs.txHash(input)),
            tlvs = TlvStreamSerializer(false, readers).read(input)
        )
    }
}

/** This message is sent by our peer when it refuses to create or sign a refund transaction. */
data class SwapInRefundFailure(override val chainHash: BlockHash, val reason: ByteVector) : LightningMessage, HasChainHash {
    constructor(chainHash: BlockHash, message: String) : this(chainHash, ByteVector(message.encodeToByteArray()))

    override val type: Long get() = SwapInRefundFailure.type

    fun toAscii(): String = reason.toByteArray().decodeToString()

    override fun write(out: Output) {
        LightningCodecs.writeBytes(chainHash.value, out)
        LightningCodecs.writeU16(reason.size(), out)
        LightningCodecs.writeBytes(reason, out)
    }

    companion object : LightningMessageReader<SwapInRefundFailure> {
        const val type: Long = 35033

        override fun read(input: Input): SwapInRefundFailure = SwapInRefundFailure(
            chainHash = BlockHash(LightningCodecs.bytes(input, 32)),
            reason = LightningCodecs.bytes(input, LightningCodecs.u16(input)).byteVector()
        )
    }
}

data class RecommendedFeerates(
    override val chainHash: BlockHash,
    val fundingFeerate: FeeratePerKw,
    val commitmentFeerate: FeeratePerKw,
    val tlvStream: TlvStream<RecommendedFeeratesTlv> = TlvStream.empty(),
) : LightningMessage, HasChainHash {
    override val type: Long get() = RecommendedFeerates.type

    override fun write(out: Output) {
        LightningCodecs.writeBytes(chainHash.value, out)
        LightningCodecs.writeU32(fundingFeerate.toLong().toInt(), out)
        LightningCodecs.writeU32(commitmentFeerate.toLong().toInt(), out)
        TlvStreamSerializer(false, readers).write(tlvStream, out)
    }

    companion object : LightningMessageReader<RecommendedFeerates> {
        const val type: Long = 39409

        @Suppress("UNCHECKED_CAST")
        private val readers = mapOf(
            RecommendedFeeratesTlv.FundingFeerateRange.tag to RecommendedFeeratesTlv.FundingFeerateRange as TlvValueReader<RecommendedFeeratesTlv>,
            RecommendedFeeratesTlv.CommitmentFeerateRange.tag to RecommendedFeeratesTlv.CommitmentFeerateRange as TlvValueReader<RecommendedFeeratesTlv>,
        )

        override fun read(input: Input): RecommendedFeerates = RecommendedFeerates(
            chainHash = BlockHash(LightningCodecs.bytes(input, 32)),
            fundingFeerate = FeeratePerKw(LightningCodecs.u32(input).toLong().sat),
            commitmentFeerate = FeeratePerKw(LightningCodecs.u32(input).toLong().sat),
            tlvStream = TlvStreamSerializer(false, readers).read(input)
        )
    }
}

data class PeerStorageStore(val eps: EncryptedPeerStorage) : LightningMessage {
    override val type: Long get() = PeerStorageStore.type

    override fun write(out: Output) {
        LightningCodecs.writeU16(eps.data.size(), out)
        LightningCodecs.writeBytes(eps.data, out)
    }

    companion object : LightningMessageReader<PeerStorageStore> {
        const val type: Long = 7

        override fun read(input: Input): PeerStorageStore {
            return PeerStorageStore(EncryptedPeerStorage(LightningCodecs.bytes(input, LightningCodecs.u16(input)).toByteVector()))
        }
    }
}

data class PeerStorageRetrieval(val eps: EncryptedPeerStorage) : LightningMessage {
    override val type: Long get() = PeerStorageRetrieval.type

    override fun write(out: Output) {
        LightningCodecs.writeU16(eps.data.size(), out)
        LightningCodecs.writeBytes(eps.data, out)
    }

    companion object : LightningMessageReader<PeerStorageRetrieval> {
        const val type: Long = 9

        override fun read(input: Input): PeerStorageRetrieval {
            return PeerStorageRetrieval(EncryptedPeerStorage(LightningCodecs.bytes(input, LightningCodecs.u16(input)).toByteVector()))
        }
    }
}

data class UnknownMessage(override val type: Long) : LightningMessage {
    override fun write(out: Output) = TODO("Serialization of unknown messages is not implemented")
}