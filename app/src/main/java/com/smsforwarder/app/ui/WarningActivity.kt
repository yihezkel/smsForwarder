package com.smsforwarder.app.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.smsforwarder.app.SmsForwarderApp

class WarningActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            val app = applicationContext as SmsForwarderApp
            val latest by produceState<String?>(initialValue = null) {
                value = app.database.health().latest()?.issues
            }
            Column(
                Modifier.fillMaxSize().background(Color(0xFFB71C1C)).padding(24.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text("SMS FORWARDER", color = Color.White, fontSize = 28.sp, fontWeight = FontWeight.Bold)
                Text("NOT WORKING", color = Color.White, fontSize = 36.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(24.dp))
                Text(
                    text = latest ?: "Checking…",
                    color = Color.White, fontSize = 18.sp
                )
                Spacer(Modifier.height(32.dp))
                Button(onClick = {
                    startActivity(android.content.Intent(this@WarningActivity, MainActivity::class.java))
                    finish()
                }) { Text("Open app") }
                Spacer(Modifier.height(8.dp))
                Button(onClick = { finish() }) { Text("Dismiss") }
            }
        }
    }
}
