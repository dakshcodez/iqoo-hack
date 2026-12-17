package com.gharparakh.tap.android

import com.gharparakh.telemetry.LOG_TAG
import android.content.Context
import android.util.Log
import com.gharparakh.tap.LogisticTapClassifier
import com.gharparakh.tap.RuleClassifier
import com.gharparakh.tap.TapClassifier

/**
 * Picks the tap classifier the app runs. The learned model is used only when a trained file
 * ships in assets; otherwise the rule fallback runs, calibrated if tap-rule.txt exists.
 * Both files come from ml/tap/train.py.
 */
object TapModelStore {
    const val LOGREG_ASSET = "models/tap-logreg.txt"
    const val RULE_ASSET = "models/tap-rule.txt"

    fun load(context: Context, preferLearned: Boolean = true): TapClassifier {
        if (preferLearned) {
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
