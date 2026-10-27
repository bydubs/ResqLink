package com.rescuecircle.ui

import android.content.Intent
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.google.firebase.auth.FirebaseAuth
import com.rescuecircle.databinding.ActivityProfileBinding
import com.rescuecircle.utils.FirebaseRepository
import com.rescuecircle.utils.PrefsManager
import kotlinx.coroutines.launch

class ProfileActivity : AppCompatActivity() {

    private lateinit var b: ActivityProfileBinding
    private lateinit var prefs: PrefsManager

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityProfileBinding.inflate(layoutInflater)
        prefs = PrefsManager(this)
        setContentView(b.root)

        // First load from local prefs for immediate UI
        loadProfileUI()
        
        // Then sync from Firestore to get latest updates
        syncAndRefresh()

        b.btnBack.setOnClickListener { finish() }
        b.ivProfileAvatar.setOnClickListener {
            val intent = Intent(this, UserInfoActivity::class.java)
            intent.putExtra("is_edit_mode", true)
            startActivity(intent)
        }
    }

    override fun onResume() {
        super.onResume()
        loadProfileUI()
        syncAndRefresh()
    }

    private fun syncAndRefresh() {
        lifecycleScope.launch {
            try {
                FirebaseRepository.syncProfileToPrefs(prefs)
                loadProfileUI()
            } catch (e: Exception) {
                // Ignore sync errors, stick with local data
            }
        }
    }

    private fun loadProfileUI() {
        val user = FirebaseAuth.getInstance().currentUser
        val savedName = prefs.getDisplayName()
        val displayName: String = when {
            savedName.isNotEmpty() && savedName != "User" -> savedName
            !user?.displayName.isNullOrEmpty()            -> user!!.displayName!!
            else                                          -> "User"
        }
        b.tvUserName.text = displayName
        // Show saved address in the subtitle, fall back to "Philippines"
        val address = prefs.getHomeAddress()
        b.tvUserLocation.text = if (address.isNotEmpty()) address else "Philippines"
        b.tvEmail.text = user?.email.orEmpty().ifEmpty { "—" }
        b.tvAge.text = prefs.getAge().ifEmpty { "—" }
        b.tvContact.text = prefs.getPhone().ifEmpty { "Not set" }
        b.tvBloodType.text = prefs.getBloodType().ifEmpty { "—" }
        b.tvAllergies.text = prefs.getAllergies().ifEmpty { "None" }
        b.tvAddress.text = address.ifEmpty { "Not set" }
        b.tvOccupation.text = prefs.getOccupation().ifEmpty { "—" }
        b.tvEmergencyContact.text = listOf(prefs.getEmergencyName(), prefs.getEmergencyNumber()).filter { it.isNotEmpty() }.joinToString("\n").ifEmpty { "Not set" }
    }
}
