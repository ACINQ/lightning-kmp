package fr.acinq.lightning.blockchain.electrum

import fr.acinq.bitcoin.*
import fr.acinq.lightning.Lightning.randomBytes32
import fr.acinq.lightning.SwapInParams
import fr.acinq.lightning.tests.utils.LightningTestSuite
import fr.acinq.lightning.utils.sat
import kotlin.test.Test
import kotlin.test.assertEquals

class WalletStateTestsCommon : LightningTestSuite() {

    private val dummyPubkey = PublicKey.fromHex("02eae982c8563a1c256ee9b4655af7d4c0dc545d1e5c350a68c5f8902cd4cf3021")
    private val dummyScript = Script.pay2wpkh(dummyPubkey)

    @Test
    fun `rejected utxos`() {
        val parentTx = Transaction(2, listOf(TxIn(OutPoint(TxId(randomBytes32()), 1), 0)), (1..4).map { TxOut((it * 10_000).sat, dummyScript) }, 0)
        val taproot = listOf(
            WalletState.Utxo(parentTx.txid, 0, 100, parentTx, WalletState.AddressMeta.Derived(0)), // rejected
            WalletState.Utxo(parentTx.txid, 1, 100, parentTx, WalletState.AddressMeta.Derived(1)), // not rejected
        )
        val legacy = listOf(
            WalletState.Utxo(parentTx.txid, 2, 100, parentTx, WalletState.AddressMeta.Single), // rejected
            WalletState.Utxo(parentTx.txid, 3, 100, parentTx, WalletState.AddressMeta.Single), // not rejected
        )
        val wallet = WalletState(
            mapOf(
                "taproot" to WalletState.AddressState(WalletState.AddressMeta.Derived(0), alreadyUsed = true, taproot),
                "legacy" to WalletState.AddressState(WalletState.AddressMeta.Single, alreadyUsed = true, legacy),
            )
        )
        val rejected = setOf(OutPoint(parentTx, 0), OutPoint(parentTx, 2))
        val swapInParams = SwapInParams(minConfirmations = 3, maxConfirmations = 10, refundDelay = 15)
        run {
            val withConf = wallet.withConfirmations(currentBlockHeight = 101, swapInParams, rejected)
            assertEquals(listOf(taproot[1], legacy[1]), withConf.weaklyConfirmed)
            assertEquals(listOf(), withConf.deeplyConfirmed)
            assertEquals(listOf(taproot[0]), withConf.rejected)
            assertEquals(listOf(legacy[0]), withConf.lockedUntilRefund)
            assertEquals(listOf(), withConf.readyForRefund)
        }
        run {
            val withConf = wallet.withConfirmations(currentBlockHeight = 105, swapInParams, rejected)
            assertEquals(listOf(), withConf.weaklyConfirmed)
            assertEquals(listOf(taproot[1], legacy[1]), withConf.deeplyConfirmed)
            assertEquals(listOf(taproot[0]), withConf.rejected)
            assertEquals(listOf(legacy[0]), withConf.lockedUntilRefund)
            assertEquals(listOf(), withConf.readyForRefund)
        }
        run {
            val withConf = wallet.withConfirmations(currentBlockHeight = 110, swapInParams, rejected)
            assertEquals(listOf(), withConf.deeplyConfirmed)
            assertEquals(listOf(taproot[0]), withConf.rejected)
            assertEquals(listOf(taproot[1], legacy[0], legacy[1]), withConf.lockedUntilRefund)
            assertEquals(listOf(), withConf.readyForRefund)
        }
        run {
            // Once the refund delay is reached, rejected utxos can be unilaterally refunded.
            val withConf = wallet.withConfirmations(currentBlockHeight = 114, swapInParams, rejected)
            assertEquals(listOf(), withConf.deeplyConfirmed)
            assertEquals(listOf(), withConf.rejected)
            assertEquals(listOf(), withConf.lockedUntilRefund)
            assertEquals(taproot + legacy, withConf.readyForRefund)
        }
        run {
            // Without rejected utxos, nothing changes.
            val withConf = wallet.withConfirmations(currentBlockHeight = 105, swapInParams)
            assertEquals(taproot + legacy, withConf.deeplyConfirmed)
            assertEquals(listOf(), withConf.rejected)
        }
    }

}
