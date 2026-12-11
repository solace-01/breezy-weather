package org.breezyweather.personal.ui.compare

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.compose.setContent
import dagger.hilt.android.AndroidEntryPoint
import org.breezyweather.common.activities.BreezyActivity

@AndroidEntryPoint
class ModelCompareActivity : BreezyActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            ModelCompareScreen(
                onBackPressed = { finish() }
            )
        }
    }

    companion object {
        const val KEY_FORMATTED_LOCATION_ID = "FORMATTED_LOCATION_ID"

        fun start(context: Context, formattedId: String?) {
            val intent = Intent(context, ModelCompareActivity::class.java).apply {
                if (!formattedId.isNullOrEmpty()) {
                    putExtra(KEY_FORMATTED_LOCATION_ID, formattedId)
                }
            }
            context.startActivity(intent)
        }
    }
}
