package com.rescuecircle.ui

import android.graphics.Color
import android.os.Bundle
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.rescuecircle.databinding.ActivityTermsBinding

/** The Terms and Agreement: read it, tick the box, accept. A line starting with "• " is a bullet. */
class TermsActivity : AppCompatActivity() {

    private val sections = listOf(
        "1. Acceptance of Terms" to listOf(
            "By downloading, installing, or using ResQLink, you agree to these Terms of Service. If you do not agree, do not use the application."),
        "2. Purpose of the Application" to listOf(
            "The app is designed to:",
            "• Allow users to send SOS alerts in case of emergencies.",
            "• Share geolocation data with authorized emergency responders.",
            "• Facilitate faster and more coordinated rescue operations.",
            "The app does not replace direct communication with emergency hotlines or government response systems."),
        "3. User Responsibilities\nYou agree to:" to listOf(
            "• Provide accurate personal information when creating an account.",
            "• Use the app only for legitimate emergency purposes.",
            "• Avoid sending false or misleading alerts.",
            "• Maintain the confidentiality of your login credentials.",
            "Any misuse of the app (including false emergency reports) may result in account suspension and legal consequences."),
        "4. Location Data" to listOf(
            "To provide accurate emergency assistance, the app requires access to your real-time location (GPS).",
            "• Your location is shared only during active emergency alerts.",
            "• Location data is encrypted and transmitted securely.",
            "• The app may continue to access location data in the background during emergencies, even if the app is closed.",
            "You can disable location sharing in your device settings, but doing so may limit the app's functionality."),
        "5. Data Privacy" to listOf(
            "Your personal data including name, contact information, and emergency details will be used solely for rescue and response purposes. We do not sell or share your information with third parties, except:",
            "• Authorized emergency agencies.",
            "• Legal authorities when required by law.",
            "Please review our Privacy Policy for more details."),
        "6. Intellectual Property" to listOf(
            "All content, logos, icons, and code within ResQLink are the property of the development team and protected by copyright laws. You may not reproduce, modify, or distribute the app's materials without permission."),
        "7. Modifications to Terms" to listOf(
            "We reserve the right to modify these Terms at any time. Updates will be posted within the app, and continued use after changes implies acceptance.")
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val b = ActivityTermsBinding.inflate(layoutInflater)
        setContentView(b.root)

        fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
        sections.forEach { (heading, lines) ->
            b.termsList.addView(TextView(this).apply {
                text = heading; textSize = 15f; setTextColor(Color.WHITE)
                setTypeface(null, android.graphics.Typeface.BOLD)
                setPadding(0, dp(16), 0, dp(4))
            })
            lines.forEach { line ->
                b.termsList.addView(TextView(this).apply {
                    val bullet = line.startsWith("• ")
                    text = line; textSize = 12f; setTextColor(0xFF8A8F9A.toInt()); setLineSpacing(dp(3).toFloat(), 1f)
                    setPadding(if (bullet) dp(10) else 0, 0, 0, dp(3))
                }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            }
        }

        b.cbAgree.setOnCheckedChangeListener { _, checked -> b.btnAccept.isEnabled = checked }
        b.btnAccept.setOnClickListener { finish() }
    }
}
