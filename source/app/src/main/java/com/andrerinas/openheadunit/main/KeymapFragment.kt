package com.andrerinas.openheadunit.main

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.fragment.app.Fragment
import androidx.core.content.ContextCompat
import androidx.navigation.fragment.findNavController
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.andrerinas.openheadunit.App
import com.andrerinas.openheadunit.R
import com.andrerinas.openheadunit.connection.CheryCanKeyBridge
import com.andrerinas.openheadunit.contract.KeyIntent
import com.andrerinas.openheadunit.utils.AppLog
import com.andrerinas.openheadunit.utils.IntentFilters
import com.andrerinas.openheadunit.utils.Settings
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch

class KeymapFragment : Fragment(), MainActivity.KeyListener {

    private lateinit var toolbar: MaterialToolbar
    private lateinit var recyclerView: RecyclerView
    private lateinit var keypressDebuggerTextView: TextView
    private lateinit var canSniffText: TextView
    private lateinit var adapter: KeymapAdapter
    private lateinit var settings: Settings
    private val RESET_ITEM_ID = 1003

    private var assignTargetCode = KeyEvent.KEYCODE_UNKNOWN
    private var assignDialog: androidx.appcompat.app.AlertDialog? = null

    /** 录入用的媒体会话；只在页面可见期间存在，见 [startCaptureSession]。 */
    private var captureSession: android.media.session.MediaSession? = null

    private companion object {
        const val CAPTURE_SESSION_TAG = "DPcarKeyCapture"
    }

    data class KeymapItem(val nameResId: Int, val keyCode: Int)

    private val keyList = listOf(
        KeymapItem(R.string.key_soft_left, KeyEvent.KEYCODE_SOFT_LEFT),
        KeymapItem(R.string.key_soft_right, KeyEvent.KEYCODE_SOFT_RIGHT),
        KeymapItem(R.string.key_back, KeyEvent.KEYCODE_BACK),
        KeymapItem(R.string.key_dpad_up, KeyEvent.KEYCODE_DPAD_UP),
        KeymapItem(R.string.key_dpad_down, KeyEvent.KEYCODE_DPAD_DOWN),
        KeymapItem(R.string.key_dpad_left, KeyEvent.KEYCODE_DPAD_LEFT),
        KeymapItem(R.string.key_dpad_right, KeyEvent.KEYCODE_DPAD_RIGHT),
        KeymapItem(R.string.key_dpad_center, KeyEvent.KEYCODE_DPAD_CENTER),
        KeymapItem(R.string.key_media_play, KeyEvent.KEYCODE_MEDIA_PLAY),
        KeymapItem(R.string.key_media_pause, KeyEvent.KEYCODE_MEDIA_PAUSE),
        KeymapItem(R.string.key_media_play_pause, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE),
        KeymapItem(R.string.key_media_next, KeyEvent.KEYCODE_MEDIA_NEXT),
        KeymapItem(R.string.key_media_prev, KeyEvent.KEYCODE_MEDIA_PREVIOUS),
        KeymapItem(R.string.key_search, KeyEvent.KEYCODE_SEARCH),
        KeymapItem(R.string.key_call, KeyEvent.KEYCODE_CALL),
        KeymapItem(R.string.key_endcall, KeyEvent.KEYCODE_ENDCALL),
        KeymapItem(R.string.key_music, KeyEvent.KEYCODE_MUSIC),
        KeymapItem(R.string.key_nav, 65538),
        KeymapItem(R.string.key_night, KeyEvent.KEYCODE_N),
        KeymapItem(R.string.key_enter, KeyEvent.KEYCODE_ENTER),
        KeymapItem(R.string.key_home, KeyEvent.KEYCODE_HOME),
        KeymapItem(R.string.key_app_switch, KeyEvent.KEYCODE_APP_SWITCH),
        KeymapItem(R.string.key_button_a, KeyEvent.KEYCODE_BUTTON_A),
        KeymapItem(R.string.key_button_b, KeyEvent.KEYCODE_BUTTON_B)
    )

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View? {
        return inflater.inflate(R.layout.fragment_keymap, container, false)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        
        settings = Settings(requireContext())
        
        keypressDebuggerTextView = view.findViewById(R.id.keypress_debugger_text)
        toolbar = view.findViewById(R.id.toolbar)
        recyclerView = view.findViewById(R.id.recycler_view)
        
        recyclerView.layoutManager = LinearLayoutManager(requireContext())
        adapter = KeymapAdapter(keyList, settings.keyCodes) { item ->
            showAssignDialog(item)
        }
        recyclerView.adapter = adapter

        setupToolbar()
        setupWheelControls(view)

        // Ensure fragment can receive key events
        view.isFocusableInTouchMode = true
        view.requestFocus()
        view.setOnKeyListener { _, _, event ->
            onKeyEvent(event)
        }
    }

    /**
     * 方控合并区（2026-12-13 用户要求）：转发开关 + CAN 键值填写 + 最近侦听值。
     * 原来「方向盘按键转发」和「按键映射」是设置里两个入口，现在全收到这一页。
     */
    private fun setupWheelControls(view: View) {
        canSniffText = view.findViewById(R.id.can_sniff_text)
        refreshSniffText()

        val wheelSwitch = view.findViewById<MaterialSwitch>(R.id.steering_wheel_switch)
        wheelSwitch.isChecked = settings.steeringWheelMediaKeys
        wheelSwitch.setOnCheckedChangeListener { _, isChecked ->
            settings.steeringWheelMediaKeys = isChecked
            // 与设置页保存路径一致：两条通道都立刻重算，不等下次重连。
            // CAN 关掉时必须马上解绑并还原放行位，否则会拖着系统状态栏。
            App.provide(requireContext()).steeringWheelKeyForwarder.refresh()
            App.provide(requireContext()).cheryCanKeyBridge.refresh()
            AppLog.i("Keymap: 方控转发 → $isChecked")
        }

        bindCanKeyField(view, R.id.can_key_previous, { settings.canKeyPrevious }) { settings.canKeyPrevious = it }
        bindCanKeyField(view, R.id.can_key_next, { settings.canKeyNext }) { settings.canKeyNext = it }
        bindCanKeyField(view, R.id.can_key_play_pause, { settings.canKeyPlayPause }) { settings.canKeyPlayPause = it }
    }

    /**
     * CAN 键值输入框：回车或失焦即保存（与热点凭据一致的手感）。
     * 映射是每次按键现读偏好，所以保存后立即生效，不需重连。
     * 非法输入不静默吐掉：明确提示并回填原值。
     */
    private fun bindCanKeyField(view: View, id: Int, get: () -> Int, set: (Int) -> Unit) {
        val field = view.findViewById<EditText>(id)
        field.setText(get().toString())
        val save = {
            val parsed = field.text?.toString()?.trim().orEmpty().toIntOrNull()
            if (parsed == null || parsed < 0 || parsed > 65535) {
                Toast.makeText(requireContext(), R.string.can_key_invalid, Toast.LENGTH_SHORT).show()
                field.setText(get().toString())
            } else if (parsed != get()) {
                set(parsed)
                AppLog.i("Keymap: CAN 键值 id=$id → $parsed")
                Toast.makeText(requireContext(), R.string.can_key_saved, Toast.LENGTH_SHORT).show()
            }
        }
        field.setOnFocusChangeListener { _, hasFocus -> if (!hasFocus) save() }
        field.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE || actionId == EditorInfo.IME_ACTION_NEXT) {
                save()
                true
            } else false
        }
    }

    /** 侦听值只在 CAN 回调里更新（需投屏在线），这里回到页面时读一次就够。 */
    private fun refreshSniffText() {
        val key = CheryCanKeyBridge.lastCanKey
        canSniffText.text = if (key == 0) {
            getString(R.string.can_sniff_none)
        } else {
            getString(R.string.can_sniff_value, key)
        }
    }

    private fun setupToolbar() {
        toolbar.setNavigationOnClickListener {
            findNavController().popBackStack()
        }
        
        val resetItem = toolbar.menu.add(0, RESET_ITEM_ID, 0, getString(R.string.reset))
        resetItem.setShowAsAction(android.view.MenuItem.SHOW_AS_ACTION_ALWAYS)
        resetItem.setActionView(R.layout.layout_reset_button)
        
        val resetButton = resetItem.actionView?.findViewById<MaterialButton>(R.id.reset_button_widget)
        resetButton?.setOnClickListener {
            settings.keyCodes = mutableMapOf()
            adapter.updateCodes(settings.keyCodes)
            Toast.makeText(requireContext(), getString(R.string.key_mappings_reset), Toast.LENGTH_SHORT).show()
        }
    }

    private fun showAssignDialog(item: KeymapItem) {
        assignTargetCode = item.keyCode
        val name = getString(item.nameResId)
        
        // Using MaterialAlertDialogBuilder with DarkAlertDialog style for consistency and compatibility
        assignDialog = MaterialAlertDialogBuilder(requireContext(), R.style.DarkAlertDialog)
            .setTitle(name)
            .setMessage(getString(R.string.press_key_to_assign, name))
            .setNegativeButton(R.string.cancel) { dialog, _ ->
                assignTargetCode = KeyEvent.KEYCODE_UNKNOWN
                dialog.dismiss()
            }
            .setOnDismissListener {
                assignTargetCode = KeyEvent.KEYCODE_UNKNOWN
                assignDialog = null
            }
            .create()

        // Important: We need to set the listener on the dialog to catch keys like ENTER
        assignDialog?.setOnKeyListener { _, _, event ->
            onKeyEvent(event)
        }

        assignDialog?.show()
    }

    private val keyCodeReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == "com.andrerinas.openheadunit.DEBUG_KEY") {
                val action = (intent.getStringExtra("action") ?: "unknown").replace("com.andrerinas.openheadunit.", "")
                
                // Try to find a keycode in various common extras
                val extractedCode = intent.getIntExtra("keyCode", -1).takeIf { it != -1 }
                    ?: intent.getByteExtra("extra_key_value", 0).toInt().takeIf { it != 0 }
                    ?: intent.getIntExtra("CLICK_KEY", -1).takeIf { it != -1 }
                    ?: intent.getIntExtra("com.winca.service.Setting.KEY_ACTION_EXTRA", -1).takeIf { it != -1 }

                val extras = intent.extras?.keySet()
                    ?.filter { it != "action" && it != "keyCode" && it != "extra_key_value" }
                    ?.joinToString { "$it=${intent.extras?.get(it)}" } ?: ""
                
                val codeText = if (extractedCode != null) "CODE: $extractedCode" else "NO CODE"
                val displayText = "Action: $action\n$codeText\n$extras"
                
                keypressDebuggerTextView.text = displayText
                keypressDebuggerTextView.setTextColor(ContextCompat.getColor(requireContext(), R.color.brand_teal))
                return
            }

            val event: KeyEvent? = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
                intent.getParcelableExtra(KeyIntent.extraEvent, KeyEvent::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableExtra(KeyIntent.extraEvent)
            }
            onKeyEvent(event)
        }
    }

    override fun onResume() {
        super.onResume()
        refreshSniffText()
        val filter = IntentFilters.keyEvent
        filter.addAction("com.andrerinas.openheadunit.DEBUG_KEY")
        ContextCompat.registerReceiver(requireContext(), keyCodeReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        startCaptureSession()
    }

    override fun onPause() {
        stopCaptureSession()
        super.onPause()
        context?.unregisterReceiver(keyCodeReceiver)
    }

    /**
     * 录入期间接管媒体键（2026-12-29）。
     *
     * 多数车机把方向盘上的播放/暂停/切歌派给"最近活跃的 MediaSession"，而不是前台窗口的
     * [KeyEvent]。原来只有投屏中才建会话（[com.andrerinas.openheadunit.connection.SteeringWheelKeyForwarder]
     * 要求 ICCOA 会话在线、HiCar 的 `MediaKeys` 要求按键就绪 + 媒体焦点），在设置页录入时本应用
     * 没有任何会话，按键被系统或车机自带应用吃掉，键位页完全收不到。
     *
     * 这里在页面可见期间临时建一个只用于录入的会话，收到按键直接喂给 [onKeyEvent]；离开页面立即
     * 释放，把按键还给原来的持有者（投屏中的转发会话仍然 active，系统会退回给它）。
     */
    private fun startCaptureSession() {
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.LOLLIPOP) return
        if (captureSession != null) return
        try {
            val session = android.media.session.MediaSession(
                requireContext().applicationContext, CAPTURE_SESSION_TAG
            )
            @Suppress("DEPRECATION") // API 26+ 忽略；21..25 需要它才会收到媒体键
            session.setFlags(
                android.media.session.MediaSession.FLAG_HANDLES_MEDIA_BUTTONS or
                        android.media.session.MediaSession.FLAG_HANDLES_TRANSPORT_CONTROLS
            )
            session.setCallback(object : android.media.session.MediaSession.Callback() {
                override fun onMediaButtonEvent(mediaButtonIntent: Intent): Boolean {
                    val event = extractKeyEvent(mediaButtonIntent)
                        ?: return super.onMediaButtonEvent(mediaButtonIntent)
                    AppLog.i(
                        "Keymap: 媒体会话捕获 keyCode=${event.keyCode} action=${event.action} " +
                                "repeat=${event.repeatCount}"
                    )
                    onKeyEvent(event)
                    // 录入期间一律吃掉，别让系统或车机应用再响应一次。
                    return true
                }
            })
            // 声明 STATE_PLAYING 才会成为"最近活跃会话"，系统据此把方向盘媒体键派过来。
            session.setPlaybackState(
                android.media.session.PlaybackState.Builder()
                    .setState(
                        android.media.session.PlaybackState.STATE_PLAYING,
                        android.media.session.PlaybackState.PLAYBACK_POSITION_UNKNOWN,
                        1.0f
                    )
                    .setActions(
                        android.media.session.PlaybackState.ACTION_PLAY or
                                android.media.session.PlaybackState.ACTION_PAUSE or
                                android.media.session.PlaybackState.ACTION_PLAY_PAUSE or
                                android.media.session.PlaybackState.ACTION_SKIP_TO_NEXT or
                                android.media.session.PlaybackState.ACTION_SKIP_TO_PREVIOUS or
                                android.media.session.PlaybackState.ACTION_STOP
                    )
                    .build()
            )
            session.isActive = true
            captureSession = session
            AppLog.i("Keymap: 录入用媒体会话已建立（页面可见期间接管媒体键）")
        } catch (t: Throwable) {
            AppLog.w("Keymap: 录入用媒体会话建立失败: $t")
            captureSession = null
        }
    }

    private fun stopCaptureSession() {
        try {
            captureSession?.let {
                it.isActive = false
                it.release()
            }
        } catch (t: Throwable) {
            AppLog.v("Keymap: 录入用媒体会话释放异常: $t")
        }
        captureSession = null
    }

    private fun extractKeyEvent(intent: Intent): KeyEvent? {
        return if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(Intent.EXTRA_KEY_EVENT, KeyEvent::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(Intent.EXTRA_KEY_EVENT)
        }
    }

    override fun onAttach(context: Context) {
        super.onAttach(context)
        (activity as? MainActivity)?.let {
            it.setDefaultKeyMode(Activity.DEFAULT_KEYS_DISABLE)
            it.keyListener = this
        }
    }

    override fun onDetach() {
        (activity as? MainActivity)?.let {
            it.setDefaultKeyMode(Activity.DEFAULT_KEYS_SHORTCUT)
            it.keyListener = null
        }
        super.onDetach()
    }

    override fun onKeyEvent(event: KeyEvent?): Boolean {
        if (event == null) return false

        val keyCode = event.keyCode
        // Only ignore BACK if we are NOT in assignment mode
        if (keyCode == KeyEvent.KEYCODE_BACK && assignTargetCode == KeyEvent.KEYCODE_UNKNOWN) return false

        val keyName = try { KeyEvent.keyCodeToString(keyCode).replace("KEYCODE_", "") } catch (e: Exception) { "UNKNOWN" }
        val actionName = if (event.action == KeyEvent.ACTION_DOWN) "DOWN" else "UP"
        
        AppLog.i("KeymapFragment: Captured $keyName ($keyCode) $actionName")
        
        keypressDebuggerTextView.text = getString(R.string.keymap_test_event, keyName, keyCode, actionName)
        keypressDebuggerTextView.setTextColor(ContextCompat.getColor(requireContext(), R.color.brand_teal))

        if (assignTargetCode != KeyEvent.KEYCODE_UNKNOWN) {
            // Only finalize assignment on ACTION_UP to avoid accidental multiple mappings
            if (event.action == KeyEvent.ACTION_UP) {
                val codesMap = settings.keyCodes
                
                // Map: Logical (AA) -> Physical (HW)
                codesMap[assignTargetCode] = keyCode
                
                settings.keyCodes = codesMap
                adapter.updateCodes(codesMap)
                
                val targetName = getString(keyList.find { it.keyCode == assignTargetCode }?.nameResId ?: R.string.keymap)
                Toast.makeText(requireContext(), getString(R.string.key_assigned, keyName, targetName), Toast.LENGTH_SHORT).show()
                
                assignDialog?.dismiss()
            }
            return true
        }

        return false
    }

    inner class KeymapAdapter(
        private val items: List<KeymapItem>,
        private var codesMap: Map<Int, Int>,
        private val onClick: (KeymapItem) -> Unit
    ) : RecyclerView.Adapter<KeymapAdapter.ViewHolder>() {

        inner class ViewHolder(view: View) : RecyclerView.ViewHolder(view) {
            val nameText: TextView = view.findViewById(R.id.key_name)
            val valueText: TextView = view.findViewById(R.id.key_value)
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
            val view = LayoutInflater.from(parent.context).inflate(R.layout.item_keymap, parent, false)
            return ViewHolder(view)
        }

        override fun onBindViewHolder(holder: ViewHolder, position: Int) {
            val item = items[position]
            holder.nameText.text = getString(item.nameResId)
            
            // Map: Logical -> Physical
            val physicalKey = codesMap[item.keyCode]
            
            if (physicalKey != null) {
                holder.valueText.text = KeyEvent.keyCodeToString(physicalKey).replace("KEYCODE_", "")
            } else {
                holder.valueText.text = getString(R.string.not_set)
            }

            holder.itemView.setOnClickListener { onClick(item) }
        }

        override fun getItemCount() = items.size
        
        fun updateCodes(newMap: Map<Int, Int>) {
            codesMap = newMap
            notifyDataSetChanged()
        }
    }
}
