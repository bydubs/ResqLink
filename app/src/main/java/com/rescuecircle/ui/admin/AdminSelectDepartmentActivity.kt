package com.rescuecircle.ui.admin

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.rescuecircle.R
import com.rescuecircle.databinding.ActivityAdminSelectDepartmentBinding
import com.rescuecircle.utils.FirebaseRepository
import kotlinx.coroutines.launch

class AdminSelectDepartmentActivity : AppCompatActivity() {
    private lateinit var b: ActivityAdminSelectDepartmentBinding
    private var selectedDept: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityAdminSelectDepartmentBinding.inflate(layoutInflater)
        setContentView(b.root)

        val cards = mapOf(
            b.cardFire to Pair(b.checkFire, "Fire"),
            b.cardCrime to Pair(b.checkCrime, "Crime"),
            b.cardDisaster to Pair(b.checkDisaster, "Disaster"),
            b.cardAccident to Pair(b.checkAccident, "Accident"),
            b.cardMedical to Pair(b.checkMedical, "Medical"),
            b.cardLgu to Pair(b.checkLgu, "LGU")
        )

        cards.forEach { (card, pair) ->
            card.setOnClickListener {
                // Clear all checks and highlights
                cards.forEach { (c, v) -> v.first.visibility = View.GONE; c.setBackgroundResource(R.drawable.bg_report_option) }
                card.setBackgroundResource(R.drawable.bg_report_option_selected)
                
                // Select this one
                pair.first.visibility = View.VISIBLE
                selectedDept = pair.second
                
                // Update UI and enable the continue button
                b.tvSelected.visibility = View.VISIBLE
                b.tvSelected.text = "${pair.second} Department selected"
                b.btnContinue.isEnabled = true
            }
        }

        b.btnContinue.setOnClickListener {
            if (selectedDept == null) {
                Toast.makeText(this, "Select a department", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            getSharedPreferences("admin_prefs", MODE_PRIVATE)
                .edit().putString("department", selectedDept).apply()

            // Only approved admins may open the dashboard
            lifecycleScope.launch {
                val approved = try { FirebaseRepository.isAdmin() } catch (_: Exception) { false }
                if (approved) {
                    startActivity(Intent(this@AdminSelectDepartmentActivity, AdminDashboardActivity::class.java))
                } else {
                    Toast.makeText(this@AdminSelectDepartmentActivity,
                        "Your admin account is waiting for approval", Toast.LENGTH_LONG).show()
                    FirebaseRepository.logout()
                    startActivity(Intent(this@AdminSelectDepartmentActivity, AdminSignInActivity::class.java))
                }
                finish()
            }
        }
    }
}
