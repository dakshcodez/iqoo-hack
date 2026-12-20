package com.gharparakh.tap.android

import com.gharparakh.telemetry.LOG_TAG
import android.content.Context
import android.util.Log
import com.gharparakh.tap.LogisticTapClassifier
import com.gharparakh.tap.MlpTapClassifier
import com.gharparakh.tap.RuleClassifier
import com.gharparakh.tap.TapClassifier
import com.gharparakh.tap.TreeEnsembleTapClassifier

/**
 * Picks the tap classifier the app runs. Learned models (Tree ensemble, MLP, or Logistic) are used
 * only when a trained file ships in assets; otherwise the rule fallback runs, calibrated if
 * tap-rule.txt exists. Files come from ml/tap/train.py or ml/tap/compare_models.py.
 */
object TapModelStore {
    const val TREE_ASSET = "models/tap-tree.txt"
    const val MLP_ASSET = "models/tap-mlp.txt"
    const val LOGREG_ASSET = "models/tap-logreg.txt"
    const val RULE_ASSET = "models/tap-rule.txt"

    fun load(context: Context, preferLearned: Boolean = true): TapClassifier {
        if (preferLearned) {
            readAsset(context, TREE_ASSET)?.let { text ->
                runCatching { return TreeEnsembleTapClassifier.parse(text) }
                    .onFailure { Log.w(LOG_TAG, "tap model $TREE_ASSET rejected: ${it.message}") }
            }
            readAsset(context, MLP_ASSET)?.let { text ->
                runCatching { return MlpTapClassifier.parse(text) }
                    .onFailure { Log.w(LOG_TAG, "tap model $MLP_ASSET rejected: ${it.message}") }
            }
            readAsset(context, LOGREG_ASSET)?.let { text ->
                runCatching { return LogisticTapClassifier.parse(text) }
                    .onFailure { Log.w(LOG_TAG, "tap model $LOGREG_ASSET rejected: ${it.message}") }
            }
        }
        val params = readAsset(context, RULE_ASSET)?.let { runCatching { RuleClassifier.Params.parse(it) }.getOrNull() }
        return RuleClassifier(params ?: RuleClassifier.Params())
    }

    private fun readAsset(context: Context, path: String): String? =
        runCatching { context.assets.open(path).bufferedReader().use { it.readText() } }.getOrNull()
}
