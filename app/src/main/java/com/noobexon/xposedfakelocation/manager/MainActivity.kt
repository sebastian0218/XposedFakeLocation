package com.noobexon.xposedfakelocation.manager

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.rememberNavController
import com.noobexon.xposedfakelocation.R
import com.noobexon.xposedfakelocation.manager.localization.LocaleController
import com.noobexon.xposedfakelocation.manager.share.GoogleMapsShareResolver
import com.noobexon.xposedfakelocation.manager.share.ShareFailure
import com.noobexon.xposedfakelocation.manager.share.ShareResolveException
import com.noobexon.xposedfakelocation.manager.share.SharedPlaceInbox
import kotlinx.coroutines.launch
import com.noobexon.xposedfakelocation.manager.ui.navigation.AppNavGraph
import com.noobexon.xposedfakelocation.manager.ui.theme.XposedFakeLocationTheme
import com.noobexon.xposedfakelocation.manager.ui.theme.isDark
import org.osmdroid.config.Configuration

class MainActivity : ComponentActivity() {
    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(LocaleController.attachBaseContext(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        Configuration.getInstance().load(this, getPreferences(MODE_PRIVATE))

        enableEdgeToEdge()

        if (savedInstanceState == null) handleShareIntent(intent)

        setContent {
            val appViewModel: AppViewModel = viewModel()
            val themeOption by appViewModel.themeOption.collectAsStateWithLifecycle()

            XposedFakeLocationTheme(darkTheme = themeOption.isDark()) {
                val navController = rememberNavController()
                AppNavGraph(navController = navController)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleShareIntent(intent)
    }

    /** A location shared from Google Maps (or any app sharing a maps link). Added by 馬駿逸 & Claude. */
    private fun handleShareIntent(intent: Intent?) {
        if (intent?.action != Intent.ACTION_SEND) return
        val text = intent.getStringExtra(Intent.EXTRA_TEXT) ?: return
        Toast.makeText(this, R.string.share_resolving, Toast.LENGTH_SHORT).show()
        lifecycleScope.launch {
            try {
                val place = GoogleMapsShareResolver.resolve(applicationContext, text)
                SharedPlaceInbox.post(place)
                Toast.makeText(this@MainActivity, getString(R.string.share_resolved, place.title), Toast.LENGTH_SHORT).show()
            } catch (e: ShareResolveException) {
                val msg = when (e.failure) {
                    ShareFailure.NO_LINK -> R.string.share_failed_no_link
                    ShareFailure.NETWORK -> R.string.share_failed_network
                    ShareFailure.NOT_FOUND -> R.string.share_failed_not_found
                }
                Toast.makeText(this@MainActivity, msg, Toast.LENGTH_LONG).show()
            }
        }
    }
}
