package com.rescuecircle.ui.admin

import android.content.Intent
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import com.rescuecircle.databinding.ActivityAdminLoginSuccessBinding

class AdminLoginSuccessActivity : AppCompatActivity() {
    private lateinit var b: ActivityAdminLoginSuccessBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityAdminLoginSuccessBinding.inflate(layoutInflater)
        setContentView(b.root)

        b.btnAdminLetsExplore.setOnClickListener {
            startActivity(Intent(this, AdminSelectDepartmentActivity::class.java))
            finish()
        }
    }
}

