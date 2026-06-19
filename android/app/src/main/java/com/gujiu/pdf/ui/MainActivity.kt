package com.gujiu.pdf.ui

import android.content.Intent
import android.os.Bundle
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.fragment.app.Fragment
import com.gujiu.pdf.R
import com.gujiu.pdf.databinding.ActivityMainBinding
import com.gujiu.pdf.gujiuApp

class MainActivity : AppCompatActivity() {
    private lateinit var binding: ActivityMainBinding

    private val loginLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        supportFragmentManager.fragments.forEach { fragment ->
            if (fragment is SessionAware) fragment.onSessionChanged()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.bottomNavigation.setOnItemSelectedListener { item ->
            val fragment = when (item.itemId) {
                R.id.nav_remote -> RemoteFragment()
                R.id.nav_library -> LibraryFragment()
                R.id.nav_settings -> SettingsFragment()
                else -> return@setOnItemSelectedListener false
            }
            show(fragment)
            true
        }

        if (savedInstanceState == null) {
            binding.bottomNavigation.selectedItemId = R.id.nav_remote
            if (!gujiuApp.credentialStore.hasRemoteCredential) launchLogin()
        }
    }

    fun launchLogin() {
        loginLauncher.launch(Intent(this, LoginActivity::class.java))
    }

    private fun show(fragment: Fragment) {
        supportFragmentManager.beginTransaction()
            .replace(R.id.fragment_container, fragment)
            .commit()
    }
}

interface SessionAware {
    fun onSessionChanged()
}
