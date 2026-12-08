package co.ke.pharmatrack.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.unit.dp
import co.ke.pharmatrack.designsystem.PharmaTrackTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class RefreshableTest {
    @get:Rule val compose = createComposeRule()

    @Test fun pullingDownAScrollingPageRefreshes() {
        var refreshed = 0
        compose.setContent {
            PharmaTrackTheme {
                Refreshable(refreshing = false, onRefresh = { refreshed++ }, modifier = Modifier.fillMaxSize()) {
                    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                        repeat(40) { Text("Row $it", Modifier.height(48.dp)) }
                    }
                }
            }
        }
        compose.onRoot().performTouchInput { swipeDown(startY = top + 10f, endY = bottom, durationMillis = 600) }
        compose.waitForIdle()
        assertEquals(1, refreshed)
    }
}
