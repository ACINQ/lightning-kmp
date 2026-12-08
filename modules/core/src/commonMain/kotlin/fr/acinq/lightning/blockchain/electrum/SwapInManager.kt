package fr.acinq.lightning.blockchain.electrum

import fr.acinq.bitcoin.OutPoint
import fr.acinq.bitcoin.Transaction
import fr.acinq.lightning.SwapInParams
import fr.acinq.lightning.channel.FundingContributions.Companion.stripInputWitnesses
import fr.acinq.lightning.channel.LocalFundingStatus
import fr.acinq.lightning.channel.RbfStatus
import fr.acinq.lightning.channel.SpliceStatus
import fr.acinq.lightning.channel.states.*
import fr.acinq.lightning.io.AddWalletInputsToChannel
import fr.acinq.lightning.logging.MDCLogger
import fr.acinq.lightning.transactions.Transactions
import fr.acinq.lightning.utils.sat

internal sealed class SwapInCommand {
    data class TrySwapIn(val currentBlockHeight: Int, val wallet: WalletState, val swapInParams: SwapInParams) : SwapInCommand()
    data class UnlockWalletInputs(val inputs: Set<OutPoint>) : SwapInCommand()
    /** Our peer rejected some of our swap-in inputs: they must never be used for swaps again. */
    data class MarkRejected(val inputs: Set<OutPoint>) : SwapInCommand()
}

/**
 * This object selects inputs that are ready to be used for swaps and keeps track of those that are currently used in channel funding attempts.
 * Those inputs should not be reused, otherwise we would double-spend ourselves.
 * If the electrum server we connect to has our channel funding attempts in their mempool, those inputs wouldn't be added to our wallet at all.
 * But we cannot rely only on that, since we may connect to a different electrum server after a restart, or transactions may be evicted from their mempool.
 * Since we don't have an easy way of asking electrum to check for double-spends, we would end up with channels that are stuck waiting for confirmations.
 * This generally wouldn't be a security issue (only one of the funding attempts would succeed), unless 0-conf is used and our LSP is malicious.
 *
 * It also keeps track of inputs that our peer rejected: those are never used
 * for swaps again, but can be cooperatively refunded. They are unrelated to reserved inputs, and are never unlocked.
 * They are not persisted: after a restart, our peer will reject them again when we try to swap them.
 *
 * Note: this object is *not* thread-safe and should be used in a dedicated coroutine.
 */
class SwapInManager(private var reservedUtxos: Set<OutPoint>, private val logger: MDCLogger) {
    constructor(bootChannels: List<PersistedChannelState>, logger: MDCLogger) : this(reservedWalletInputs(bootChannels), logger)

    private var rejectedUtxos: Set<OutPoint> = emptySet()

    // When our peer rejects some of the inputs of a funding attempt, we retry with the other inputs as soon as they are
    // unlocked, instead of waiting for the next swap trigger (e.g. a new block).
    private var lastTrySwapIn: SwapInCommand.TrySwapIn? = null

    /** Inputs that our peer rejected. */
    val rejected: Set<OutPoint> get() = rejectedUtxos

    /**
     * Mark inputs as rejected by our peer.
     * We only accept rejections for inputs that we've actually tried to use in a funding attempt.
     *
     * @return the inputs that were newly marked as rejected.
     */
    internal fun markRejected(inputs: Set<OutPoint>): Set<OutPoint> {
        val accepted = inputs.intersect(reservedUtxos) - rejectedUtxos
        val ignored = inputs - reservedUtxos - rejectedUtxos
        if (ignored.isNotEmpty()) {
            logger.warning { "ignoring rejection of ${ignored.size} utxos that we didn't try to swap: ${ignored.joinToString()}" }
        }
        if (accepted.isNotEmpty()) {
            logger.warning { "swap-in wallet: ${accepted.size} utxos have been rejected by our peer: ${accepted.joinToString()}" }
        }
        reservedUtxos = reservedUtxos - accepted
        rejectedUtxos = rejectedUtxos + accepted
        return accepted
    }

    internal fun process(cmd: SwapInCommand): AddWalletInputsToChannel? = when (cmd) {
        is SwapInCommand.TrySwapIn -> {
            lastTrySwapIn = cmd
            val availableWallet = cmd.wallet.withoutReservedUtxos(reservedUtxos + rejectedUtxos).withConfirmations(cmd.currentBlockHeight, cmd.swapInParams)
            logger.info { "swap-in wallet balance: deeplyConfirmed=${availableWallet.deeplyConfirmed.balance}, weaklyConfirmed=${availableWallet.weaklyConfirmed.balance}, unconfirmed=${availableWallet.unconfirmed.balance}" }
            val utxos = availableWallet.deeplyConfirmed.filter {
                val sizeOk = Transaction.write(it.previousTx.stripInputWitnesses()).size < 65_000
                val aboveDust = it.amount >= Transactions.dustLimit(it.previousTx.txOut[it.outputIndex].publicKeyScript)
                if (!sizeOk) {
                    logger.info { "swap-in wallet: ignoring ${it.outPoint} (serialized tx too big)" }
                } else if (!aboveDust) {
                    logger.info { "swap-in wallet: ignoring ${it.outPoint} (dust amount)" }
                }
                sizeOk && aboveDust
            }
            if (utxos.balance > 0.sat) {
                logger.info { "swap-in wallet: requesting channel using ${utxos.size} utxos with balance=${utxos.balance}" }
                reservedUtxos = reservedUtxos.union(utxos.map { it.outPoint })
                AddWalletInputsToChannel(utxos)
            } else {
                null
            }
        }
        is SwapInCommand.UnlockWalletInputs -> {
            logger.debug { "releasing ${cmd.inputs.size} utxos" }
            reservedUtxos = reservedUtxos - cmd.inputs
            // The funding attempt in which our peer rejected some of our inputs has been aborted: we retry without them.
            // Since we never use rejected inputs, this cannot happen again for the funding attempt that we retry.
            lastTrySwapIn?.takeIf { cmd.inputs.any { rejectedUtxos.contains(it) } }?.let {
                logger.info { "swap-in wallet: retrying without rejected utxos" }
                process(it)
            }
        }
        is SwapInCommand.MarkRejected -> {
            markRejected(cmd.inputs)
            null
        }
    }

    companion object {
        /**
         * Return the list of wallet inputs already used in channel funding attempts.
         * These inputs should not be reused in other funding attempts, otherwise we would double-spend ourselves.
         */
        fun reservedWalletInputs(channels: List<PersistedChannelState>): Set<OutPoint> {
            return buildSet {
                for (channel in channels) {
                    // Add all unsigned inputs currently used to build a funding tx that isn't broadcast yet (creation, rbf, splice).
                    when {
                        channel is WaitForFundingSigned -> addAll(channel.signingSession.fundingTx.tx.localInputs.map { it.outPoint })
                        channel is WaitForFundingConfirmed && channel.rbfStatus is RbfStatus.WaitingForSigs -> addAll(channel.rbfStatus.session.fundingTx.tx.localInputs.map { it.outPoint })
                        channel is Normal && channel.spliceStatus is SpliceStatus.WaitingForSigs -> addAll(channel.spliceStatus.session.fundingTx.tx.localInputs.map { it.outPoint })
                        else -> {}
                    }
                    // Add all inputs from previously broadcast funding txs.
                    // We include confirmed transactions as well, in case our electrum server (and thus our wallet) isn't up-to-date.
                    when (channel) {
                        is ChannelStateWithCommitments -> channel.commitments.all
                            .map { it.localFundingStatus }
                            .forEach { fundingStatus ->
                                when (fundingStatus) {
                                    is LocalFundingStatus.UnconfirmedFundingTx -> addAll(fundingStatus.sharedTx.tx.localInputs.map { it.outPoint })
                                    is LocalFundingStatus.ConfirmedFundingTx -> addAll(fundingStatus.spentInputs)
                                }
                            }
                        else -> {}
                    }
                }
            }
        }
    }
}