/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.ui.setup

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.enableEdgeToEdge
import androidx.core.app.NotificationCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentActivity
import androidx.viewpager2.adapter.FragmentStateAdapter
import androidx.viewpager2.widget.ViewPager2
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.databinding.ActivitySetupBinding
import org.fcitx.fcitx5.android.input.voice.VoiceInputPreferences
import org.fcitx.fcitx5.android.utils.InputMethodUtil
import org.fcitx.fcitx5.android.utils.notificationManager

class SetupActivity : FragmentActivity() {

    private lateinit var viewPager: ViewPager2

    private val back = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            viewPager.currentItem -= 1
        }
    }

    private lateinit var skipButton: Button
    private lateinit var prevButton: Button
    private lateinit var nextButton: Button
    private lateinit var stepIndicator: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val binding = ActivitySetupBinding.inflate(layoutInflater)
        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { _, windowInsets ->
            val sysBars = windowInsets.getInsets(WindowInsetsCompat.Type.systemBars())
            binding.root.setPadding(sysBars.left, sysBars.top, sysBars.right, sysBars.bottom)
            windowInsets
        }
        setContentView(binding.root)
        stepIndicator = binding.stepIndicator.apply {
            val gap = (6 * resources.displayMetrics.density).toInt()
            SetupPage.entries.forEachIndexed { index, _ ->
                val segment = View(context).apply {
                    setBackgroundResource(R.drawable.qy_step_segment)
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                }
                addView(segment, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f).apply {
                    if (index > 0) marginStart = gap
                })
            }
        }
        onBackPressedDispatcher.addCallback(this, back)
        skipButton = binding.skipButton.apply {
            text = getString(R.string.skip)
            setOnClickListener { finish() }
        }
        prevButton = binding.prevButton.apply {
            text = getString(R.string.prev)
            setOnClickListener { viewPager.currentItem -= 1 }
        }
        nextButton = binding.nextButton.apply {
            setOnClickListener {
                val page = SetupPage.entries[viewPager.currentItem]
                val next = page.nextPage()
                if (next == null) {
                    finish()
                } else {
                    if (page == SetupPage.Models) Toast.makeText(this@SetupActivity, next.title, Toast.LENGTH_SHORT).show()
                    viewPager.currentItem = next.ordinal
                }
            }
        }
        viewPager = binding.viewpager.apply {
            adapter = Adapter()
            registerOnPageChangeCallback(object : ViewPager2.OnPageChangeCallback() {
                override fun onPageSelected(position: Int) = updateButtons()
            })
        }
        if (savedInstanceState == null) {
            val start = SetupPage.firstRequiredPage() ?: SetupPage.Permissions
            viewPager.setCurrentItem(start.ordinal, false)
        }
        updateButtons()
        shown = true
        createNotificationChannel()
    }

    internal fun setComplete(page: SetupPage, done: Boolean) {
        if (::stepIndicator.isInitialized) stepIndicator.getChildAt(page.ordinal).isActivated = done
    }

    private fun updateButtons() {
        val isFirstPage = viewPager.currentItem == 0
        val isLastPage = viewPager.currentItem == SetupPage.Models.ordinal

        back.isEnabled = !isFirstPage
        prevButton.visibility = if (isFirstPage) View.INVISIBLE else View.VISIBLE
        skipButton.visibility = if (isLastPage) View.INVISIBLE else View.VISIBLE
        nextButton.text = getString(if (isLastPage) R.string.done else R.string.next)

        val current = viewPager.currentItem
        for (index in 0 until stepIndicator.childCount) {
            stepIndicator.getChildAt(index).isSelected = index == current
        }
        // Adjacent fragments may not exist yet, especially when restoring the last page.
        setComplete(SetupPage.Enable, InputMethodUtil.isEnabled())
        setComplete(SetupPage.Select, InputMethodUtil.isSelected())
        setComplete(SetupPage.Permissions, checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED)
        setComplete(SetupPage.Models, VoiceInputPreferences.isAvailable())
        stepIndicator.contentDescription = getString(R.string.setup_step, current + 1, SetupPage.entries.size)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus) return
        supportFragmentManager.fragments.forEach {
            if (it.isVisible) (it as? SetupFragment)?.sync()
        }
        updateButtons()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getText(R.string.setup_channel),
                NotificationManager.IMPORTANCE_HIGH
            ).apply { description = getString(R.string.setup_keyboard) }
            notificationManager.createNotificationChannel(channel)
        }
    }

    override fun onStop() {
        if (!isFinishing && !isChangingConfigurations && SetupPage.firstRequiredPage() != null)
            NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_baseline_keyboard_24)
                .setContentTitle(getText(R.string.app_name))
                .setContentText(getText(R.string.setup_keyboard))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setContentIntent(
                    PendingIntent.getActivity(
                        this,
                        0,
                        Intent(this, javaClass),
                        PendingIntent.FLAG_IMMUTABLE
                    )
                )
                .setAutoCancel(true)
                .build()
                .let { notificationManager.notify(NOTIFY_ID, it) }
        super.onStop()
    }

    override fun onResume() {
        notificationManager.cancel(NOTIFY_ID)
        super.onResume()
    }

    private inner class Adapter : FragmentStateAdapter(this) {
        override fun getItemCount(): Int = SetupPage.entries.size

        override fun createFragment(position: Int): Fragment =
            SetupFragment().apply {
                arguments = Bundle().apply {
                    putSerializable(SetupFragment.PAGE, SetupPage.entries[position])
                }
            }
    }

    companion object {
        private var shown = false
        private const val CHANNEL_ID = "setup"
        private const val NOTIFY_ID = 233
        fun shouldShowUp() = !shown && SetupPage.firstRequiredPage() != null
    }
}
