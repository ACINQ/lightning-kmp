package fr.acinq.lightning.wire

import fr.acinq.bitcoin.crypto.musig2.IndividualNonce
import fr.acinq.bitcoin.io.Input
import fr.acinq.bitcoin.io.Output

sealed class SwapInRefundRequestTlv : Tlv {
    /** Swap-in script parameters for each input of the refund transaction, ordered by input index (see [TxAddInputTlv.SwapInParams]). */
    data class SwapInParams(val params: List<TxAddInputTlv.SwapInParams>) : SwapInRefundRequestTlv() {
        override val tag: Long get() = SwapInParams.tag
        override fun write(out: Output) = params.forEach { it.write(out) }

        companion object : TlvValueReader<SwapInParams> {
            const val tag: Long = 1109
            override fun read(input: Input): SwapInParams {
                val count = input.availableBytes / (33 + 33 + 33 + 4)
                return SwapInParams((0 until count).map { TxAddInputTlv.SwapInParams.read(input) })
            }
        }
    }

    /** User musig2 nonces for each input of the refund transaction, ordered by input index (see [TxCompleteTlv.SwapInNonces]). */
    data class SwapInNonces(val nonces: List<IndividualNonce>) : SwapInRefundRequestTlv() {
        override val tag: Long get() = SwapInNonces.tag
        override fun write(out: Output) = TxCompleteTlv.SwapInNonces(nonces).write(out)

        companion object : TlvValueReader<SwapInNonces> {
            const val tag: Long = 101
            override fun read(input: Input): SwapInNonces = SwapInNonces(TxCompleteTlv.SwapInNonces.read(input).nonces)
        }
    }
}

sealed class SwapInRefundSignaturesTlv : Tlv {
    /** Server partial signatures for each input of the refund transaction, ordered by input index (see [TxSignaturesTlv.SwapInServerPartialSigs]). */
    data class SwapInServerPartialSigs(val psigs: List<TxSignaturesTlv.PartialSignature>) : SwapInRefundSignaturesTlv() {
        override val tag: Long get() = SwapInServerPartialSigs.tag
        override fun write(out: Output) = TxSignaturesTlv.SwapInServerPartialSigs(psigs).write(out)

        companion object : TlvValueReader<SwapInServerPartialSigs> {
            const val tag: Long = 609
            override fun read(input: Input): SwapInServerPartialSigs = SwapInServerPartialSigs(TxSignaturesTlv.SwapInServerPartialSigs.read(input).psigs)
        }
    }
}
