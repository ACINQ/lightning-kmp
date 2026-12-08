package fr.acinq.lightning.blockchain.electrum

import fr.acinq.bitcoin.*
import fr.acinq.lightning.Lightning.randomBytes32
import fr.acinq.lightning.SwapInParams
import fr.acinq.lightning.blockchain.WatchConfirmed
import fr.acinq.lightning.blockchain.WatchConfirmedTriggered
import fr.acinq.lightning.channel.ChannelCommand
import fr.acinq.lightning.channel.LNChannel
import fr.acinq.lightning.channel.LocalFundingStatus
import fr.acinq.lightning.channel.TestsHelper
import fr.acinq.lightning.channel.states.Normal
import fr.acinq.lightning.channel.states.SpliceTestsCommon
import fr.acinq.lightning.channel.states.WaitForFundingSignedTestsCommon
import fr.acinq.lightning.logging.MDCLogger
import fr.acinq.lightning.tests.utils.LightningTestSuite
import fr.acinq.lightning.utils.sat
import fr.acinq.lightning.wire.SpliceLocked
import kotlin.test.*

class SwapInManagerTestsCommon : LightningTestSuite() {

    private val logger = MDCLogger(loggerFactory.newLogger(this::class))

    private val dummyPubkey = PublicKey.fromHex("02eae982c8563a1c256ee9b4655af7d4c0dc545d1e5c350a68c5f8902cd4cf3021")
    private val dummyScript = Script.pay2wpkh(dummyPubkey)
    private val dummyAddress = Bitcoin.computeP2WpkhAddress(dummyPubkey, Chain.Regtest.chainHash)

    @Test
    fun `swap funds`() {
        val mgr = SwapInManager(listOf(), logger)
        val wallet = run {
            val parentTxs = listOf(
                Transaction(2, listOf(TxIn(OutPoint(TxId(randomBytes32()), 2), 0)), listOf(TxOut(50_000.sat, dummyScript), TxOut(75_000.sat, dummyScript)), 0),
                Transaction(2, listOf(TxIn(OutPoint(TxId(randomBytes32()), 0), 0)), listOf(TxOut(25_000.sat, dummyScript)), 0)
            )
            val utxos = listOf(
                WalletState.Utxo(parentTxs[0].txid, 0, 100, parentTxs[0], WalletState.AddressMeta.Single), // deeply confirmed
                WalletState.Utxo(parentTxs[0].txid, 1, 100, parentTxs[0], WalletState.AddressMeta.Single), // deeply confirmed
                WalletState.Utxo(parentTxs[1].txid, 0, 149, parentTxs[1], WalletState.AddressMeta.Single), // recently confirmed
            )
            val addressState = WalletState.AddressState(WalletState.AddressMeta.Single, alreadyUsed = true, utxos)
            WalletState(mapOf(dummyAddress to addressState))
        }
        val cmd = SwapInCommand.TrySwapIn(currentBlockHeight = 150, wallet = wallet, swapInParams = SwapInParams(minConfirmations = 3, maxConfirmations = 720, refundDelay = 900))
        mgr.process(cmd).also { result ->
            assertNotNull(result)
            assertEquals(result.walletInputs.map { it.amount }.toSet(), setOf(50_000.sat, 75_000.sat))
        }
    }

    @Test
    fun `swap funds -- not deeply confirmed`() {
        val mgr = SwapInManager(listOf(), logger)
        val wallet = run {
            val parentTxs = listOf(
                Transaction(2, listOf(TxIn(OutPoint(TxId(randomBytes32()), 2), 0)), listOf(TxOut(50_000.sat, dummyScript)), 0),
                Transaction(2, listOf(TxIn(OutPoint(TxId(randomBytes32()), 0), 0)), listOf(TxOut(25_000.sat, dummyScript)), 0)
            )
            val utxos = listOf(
                WalletState.Utxo(parentTxs[0].txid, 0, 100, parentTxs[0], WalletState.AddressMeta.Single), // recently confirmed
                WalletState.Utxo(parentTxs[1].txid, 0, 0, parentTxs[1], WalletState.AddressMeta.Single), // unconfirmed
            )
            val addressState = WalletState.AddressState(WalletState.AddressMeta.Single, alreadyUsed = true, utxos)
            WalletState(mapOf(dummyAddress to addressState))
        }
        val cmd = SwapInCommand.TrySwapIn(currentBlockHeight = 101, wallet = wallet, swapInParams = SwapInParams(minConfirmations = 3, maxConfirmations = 720, refundDelay = 900))
        mgr.process(cmd).also { assertNull(it) }
    }

    @Test
    fun `swap funds -- max confirmations exceeded`() {
        val mgr = SwapInManager(listOf(), logger)
        val wallet = run {
            val parentTxs = listOf(
                Transaction(2, listOf(TxIn(OutPoint(TxId(randomBytes32()), 2), 0)), listOf(TxOut(50_000.sat, dummyScript)), 0),
                Transaction(2, listOf(TxIn(OutPoint(TxId(randomBytes32()), 0), 0)), listOf(TxOut(25_000.sat, dummyScript)), 0)
            )
            val utxos = listOf(
                WalletState.Utxo(parentTxs[0].txid, 0, 100, parentTxs[0], WalletState.AddressMeta.Single), // exceeds refund delay
                WalletState.Utxo(parentTxs[1].txid, 0, 120, parentTxs[1], WalletState.AddressMeta.Single), // exceeds max confirmation before refund
            )
            val addressState = WalletState.AddressState(WalletState.AddressMeta.Single, alreadyUsed = true, utxos)
            WalletState(mapOf(dummyAddress to addressState))
        }
        val cmd = SwapInCommand.TrySwapIn(currentBlockHeight = 130, wallet = wallet, swapInParams = SwapInParams(minConfirmations = 3, maxConfirmations = 10, refundDelay = 15))
        mgr.process(cmd).also { assertNull(it) }
    }

    @Test
    fun `swap funds -- rejected inputs`() {
        val mgr = SwapInManager(listOf(), logger)
        val parentTx = Transaction(2, listOf(TxIn(OutPoint(TxId(randomBytes32()), 1), 0)), listOf(TxOut(75_000.sat, dummyScript), TxOut(50_000.sat, dummyScript)), 0)
        val wallet = run {
            val utxos = listOf(
                WalletState.Utxo(parentTx.txid, 0, 100, parentTx, WalletState.AddressMeta.Single),
                WalletState.Utxo(parentTx.txid, 1, 100, parentTx, WalletState.AddressMeta.Single),
            )
            val addressState = WalletState.AddressState(WalletState.AddressMeta.Single, alreadyUsed = true, utxos)
            WalletState(mapOf(dummyAddress to addressState))
        }
        val cmd = SwapInCommand.TrySwapIn(currentBlockHeight = 150, wallet = wallet, swapInParams = SwapInParams(minConfirmations = 5, maxConfirmations = 720, refundDelay = 900))
        // Our peer cannot reject inputs that we didn't try to swap.
        assertEquals(setOf(), mgr.markRejected(setOf(OutPoint(parentTx, 0))))
        assertEquals(setOf(), mgr.rejected)
        mgr.process(cmd).also { result ->
            assertNotNull(result)
            assertEquals(result.walletInputs.map { it.outPoint }.toSet(), setOf(OutPoint(parentTx, 0), OutPoint(parentTx, 1)))
        }
        // Our peer rejects one of the inputs: we ignore unrelated inputs.
        val unrelated = OutPoint(TxId(randomBytes32()), 0)
        assertEquals(setOf(OutPoint(parentTx, 0)), mgr.markRejected(setOf(OutPoint(parentTx, 0), unrelated)))
        assertEquals(setOf(OutPoint(parentTx, 0)), mgr.rejected)
        // Rejecting the same input again is a no-op.
        assertEquals(setOf(), mgr.markRejected(setOf(OutPoint(parentTx, 0))))
        // Unlocking inputs of another funding attempt doesn't trigger a retry.
        assertNull(mgr.process(SwapInCommand.UnlockWalletInputs(setOf(unrelated))))
        // Rejected inputs are never unlocked: once the funding attempt is aborted, we immediately retry without them.
        mgr.process(SwapInCommand.UnlockWalletInputs(wallet.utxos.map { it.outPoint }.toSet())).also { result ->
            assertNotNull(result)
            assertEquals(result.walletInputs.map { it.outPoint }.toSet(), setOf(OutPoint(parentTx, 1)))
        }
        assertEquals(setOf(OutPoint(parentTx, 0)), mgr.rejected)
        // If that attempt fails for another reason, we wait for the next swap trigger.
        assertNull(mgr.process(SwapInCommand.UnlockWalletInputs(setOf(OutPoint(parentTx, 1)))))
        mgr.process(cmd.copy(currentBlockHeight = 151)).also { result ->
            assertNotNull(result)
            assertEquals(result.walletInputs.map { it.outPoint }.toSet(), setOf(OutPoint(parentTx, 1)))
        }
        mgr.process(SwapInCommand.UnlockWalletInputs(wallet.utxos.map { it.outPoint }.toSet()))
        // Rejected inputs are not persisted: after a restart, we try them again until our peer rejects them again.
        val mgr1 = SwapInManager(listOf(), logger)
        mgr1.process(cmd.copy(currentBlockHeight = 152)).also { result ->
            assertNotNull(result)
            assertEquals(result.walletInputs.map { it.outPoint }.toSet(), setOf(OutPoint(parentTx, 0), OutPoint(parentTx, 1)))
        }
        // When all inputs are rejected, we don't initiate any swap.
        mgr1.process(SwapInCommand.MarkRejected(setOf(OutPoint(parentTx, 0), OutPoint(parentTx, 1))))
        assertEquals(setOf(OutPoint(parentTx, 0), OutPoint(parentTx, 1)), mgr1.rejected)
        mgr1.process(SwapInCommand.UnlockWalletInputs(wallet.utxos.map { it.outPoint }.toSet()))
        mgr1.process(cmd.copy(currentBlockHeight = 153)).also { assertNull(it) }
    }

    @Test
    fun `swap funds -- previously used inputs`() {
        val mgr = SwapInManager(listOf(), logger)
        val wallet = run {
            val parentTx = Transaction(2, listOf(TxIn(OutPoint(TxId(randomBytes32()), 1), 0)), listOf(TxOut(75_000.sat, dummyScript)), 0)
            val utxos = listOf(WalletState.Utxo(parentTx.txid, 0, 100, parentTx, WalletState.AddressMeta.Single))
            val addressState = WalletState.AddressState(WalletState.AddressMeta.Single, alreadyUsed = true, utxos)
            WalletState(mapOf(dummyAddress to addressState))
        }
        val cmd = SwapInCommand.TrySwapIn(currentBlockHeight = 150, wallet = wallet, swapInParams = SwapInParams(minConfirmations = 5, maxConfirmations = 720, refundDelay = 900))
        mgr.process(cmd).also { assertNotNull(it) }

        // We cannot reuse the same inputs.
        mgr.process(cmd.copy(currentBlockHeight = 151)).also { assertNull(it) }

        // The channel funding attempts fails: we can now reuse those inputs.
        mgr.process(SwapInCommand.UnlockWalletInputs(wallet.utxos.map { it.outPoint }.toSet()))
        mgr.process(cmd.copy(currentBlockHeight = 152)).also { result ->
            assertNotNull(result)
            assertEquals(result.walletInputs.map { it.amount }.toSet(), setOf(75_000.sat))
        }
    }

    @Test
    fun `swap funds -- ignore inputs from pending channel`() {
        val (waitForFundingSigned, _) = WaitForFundingSignedTestsCommon.init()
        val wallet = run {
            val utxos = waitForFundingSigned.state.signingSession.fundingTx.tx.localInputs.map { i -> WalletState.Utxo(i.outPoint.txid, i.outPoint.index.toInt(), 100, i.previousTx, WalletState.AddressMeta.Single) }
            val addressState = WalletState.AddressState(WalletState.AddressMeta.Single, alreadyUsed = true, utxos)
            WalletState(mapOf(dummyAddress to addressState))
        }
        val mgr = SwapInManager(listOf(waitForFundingSigned.state), logger)
        val cmd = SwapInCommand.TrySwapIn(currentBlockHeight = 150, wallet = wallet, swapInParams = SwapInParams(minConfirmations = 5, maxConfirmations = 720, refundDelay = 900))
        mgr.process(cmd).also { assertNull(it) }

        // The pending channel is aborted: we can reuse those inputs.
        mgr.process(SwapInCommand.UnlockWalletInputs(wallet.utxos.map { it.outPoint }.toSet()))
        mgr.process(cmd).also { assertNotNull(it) }
    }

    @Test
    fun `swap funds -- ignore inputs from pending splices`() {
        val (alice, bob) = TestsHelper.reachNormal(zeroConf = true)
        val (alice1, _) = SpliceTestsCommon.spliceIn(alice, bob, listOf(50_000.sat, 75_000.sat))
        assertEquals(2, alice1.commitments.active.size)
        val inputs = alice1.commitments.active.map { it.localFundingStatus }.filterIsInstance<LocalFundingStatus.UnconfirmedFundingTx>().flatMap { it.sharedTx.tx.localInputs }
        assertEquals(3, inputs.size) // 1 initial funding input and 2 splice inputs
        val wallet = run {
            val utxos = inputs.map { i -> WalletState.Utxo(i.outPoint.txid, i.outPoint.index.toInt(), 100, i.previousTx, WalletState.AddressMeta.Single) }
            val addressState = WalletState.AddressState(WalletState.AddressMeta.Single, alreadyUsed = true, utxos)
            WalletState(mapOf(dummyAddress to addressState))
        }
        val mgr = SwapInManager(listOf(alice1.state), logger)
        val cmd = SwapInCommand.TrySwapIn(currentBlockHeight = 150, wallet = wallet, swapInParams = SwapInParams(minConfirmations = 5, maxConfirmations = 720, refundDelay = 900))
        mgr.process(cmd).also { assertNull(it) }

        // The channel is aborted: we can reuse those inputs.
        mgr.process(SwapInCommand.UnlockWalletInputs(wallet.utxos.map { it.outPoint }.toSet()))
        mgr.process(cmd).also { result ->
            assertNotNull(result)
            assertEquals(3, result.walletInputs.size)
        }
    }

    @Test
    fun `swap funds -- ignore inputs from confirmed splice`() {
        val (alice, bob) = TestsHelper.reachNormal(zeroConf = true)
        val (alice1, _) = SpliceTestsCommon.spliceIn(alice, bob, listOf(50_000.sat, 75_000.sat))
        assertEquals(2, alice1.commitments.active.size)
        assertIs<LocalFundingStatus.UnconfirmedFundingTx>(alice1.commitments.latest.localFundingStatus)
        val inputs = (alice1.commitments.latest.localFundingStatus as LocalFundingStatus.UnconfirmedFundingTx).sharedTx.tx.localInputs
        assertEquals(2, inputs.size) // 2 splice inputs
        val spliceTx = alice1.commitments.latest.localFundingStatus.signedTx!!
        val (alice2, _) = alice1.process(ChannelCommand.WatchReceived(WatchConfirmedTriggered(alice.channelId, WatchConfirmed.ChannelFundingDepthOk, 100, 2, spliceTx)))
        val (alice3, _) = alice2.process(ChannelCommand.MessageReceived(SpliceLocked(alice.channelId, spliceTx.txid)))
        assertIs<LNChannel<Normal>>(alice3)
        assertEquals(1, alice3.commitments.all.size)
        assertIs<LocalFundingStatus.ConfirmedFundingTx>(alice3.commitments.latest.localFundingStatus)
        val wallet = run {
            val utxos = inputs.map { i -> WalletState.Utxo(i.outPoint.txid, i.outPoint.index.toInt(), 100, i.previousTx, WalletState.AddressMeta.Single) }
            val addressState = WalletState.AddressState(WalletState.AddressMeta.Single, alreadyUsed = true, utxos)
            WalletState(mapOf(dummyAddress to addressState))
        }
        val mgr = SwapInManager(listOf(alice3.state), logger)
        val cmd = SwapInCommand.TrySwapIn(currentBlockHeight = 150, wallet = wallet, swapInParams = SwapInParams(minConfirmations = 5, maxConfirmations = 720, refundDelay = 900))
        mgr.process(cmd).also { assertNull(it) }
    }

}