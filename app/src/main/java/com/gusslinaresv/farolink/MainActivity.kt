package com.farolink.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import com.farolink.app.ui.FaroLinkAndroidApp

class MainActivity : ComponentActivity() {
    private val model: FaroLinkViewModel by viewModels()
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { FaroLinkAndroidApp(model) }
    }
    override fun onStop() {
        if (!isChangingConfigurations) model.stop()
        super.onStop()
    }
}
