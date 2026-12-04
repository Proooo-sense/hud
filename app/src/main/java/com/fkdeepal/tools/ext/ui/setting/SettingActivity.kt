package com.fkdeepal.tools.ext.ui.setting

import android.app.Activity
import android.content.Intent
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Bundle
import android.view.Display
import android.view.LayoutInflater
import android.view.MenuItem
import android.widget.FrameLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.preference.ListPreference
import androidx.preference.Preference
import androidx.preference.PreferenceFragmentCompat
import androidx.preference.PreferenceScreen
import androidx.preference.SwitchPreferenceCompat
import com.fkdeepal.tools.ext.AmapFloatManager
import com.fkdeepal.tools.ext.BuildConfig
import com.fkdeepal.tools.ext.R
import com.fkdeepal.tools.ext.LandColorSettingActivity
import com.fkdeepal.tools.ext.exts.toast
import com.fkdeepal.tools.ext.utils.AppUtils
import com.fkdeepal.tools.ext.utils.HudDisplayHelper
import com.fkdeepal.tools.ext.utils.PreferenceUtils
import timber.log.Timber
import java.text.SimpleDateFormat
import java.util.Locale

class SettingActivity: AppCompatActivity() {
    companion object{
        private const val TAG = "SettingActivity"

        fun startActivity(activity: Activity) {
            Timber.tag(TAG).d("启动设置Activity")
            val intent = Intent(activity, SettingActivity::class.java)
            activity.startActivity(intent)
        }
    }
    
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Timber.tag(TAG).d("SettingActivity创建")

        // 兜底根容器：PreferenceFragmentCompat 只填充 android.R.id.content，
        // 若 Fragment 初始化失败/主题解析异常，至少不会是一块纯黑屏、无法返回。
        val root = FrameLayout(this).apply {
            id = android.R.id.content
            setBackgroundColor(getColor(R.color.bg_page))
        }
        setContentView(root)

        // Fragment 事务包一层保护：任何异常都不让 Activity 直接闪退。
        runCatching {
            supportFragmentManager.beginTransaction()
                .replace(android.R.id.content, SettingFragment())
                .commitNowAllowingStateLoss()
        }.onFailure { t ->
            Timber.e(t, "设置页 Fragment 加载失败")
            Toast.makeText(this, "设置页加载失败: ${t.message}", Toast.LENGTH_LONG).show()
            finish()
        }

        supportActionBar?.setDisplayHomeAsUpEnabled(true)
    }

    override fun onBackPressed() {
        // 返回键兜底：无论 Fragment 状态如何，都能退回主界面，避免卡死黑屏。
        finish()
    }
    
    override fun onResume() {
        super.onResume()
        Timber.tag(TAG).d("SettingActivity恢复")
    }
    
    override fun onPause() {
        super.onPause()
        Timber.tag(TAG).d("SettingActivity暂停")
    }
    
    override fun onDestroy() {
        super.onDestroy()
        Timber.tag(TAG).d("SettingActivity销毁")
    }
    
    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        if (item.itemId == android.R.id.home) {
            Timber.tag(TAG).d("点击返回按钮")
            onBackPressed()
            return true
        }
        return super.onOptionsItemSelected(item)
    }
    
    class SettingFragment : PreferenceFragmentCompat() {
        private val mDisplayManager by lazy { 
            ContextCompat.getSystemService<DisplayManager>(requireContext(), DisplayManager::class.java) 
        }
        
        // 修复：将点击计数变量移到类级别
        private var mClickTime: Int = 0
        private var mFirstClickTime: Long = 0
        
        companion object {
            private const val TAG = "SettingFragment"
        }

        override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
            Timber.tag(TAG).d("创建首选项")
            runCatching {
                setPreferencesFromResource(R.xml.setting_user, rootKey)
            }.onFailure { t ->
                Timber.e(t, "加载设置项 XML 失败")
                return
            }

            runCatching { bindPreferences() }.onFailure { t ->
                Timber.e(t, "初始化设置项点击/摘要失败")
            }
        }

        /** 绑定各 Preference 的点击监听与摘要，整体包在保护里，避免单项异常拖垮整页 */
        private fun bindPreferences() {
            findPreference<ListPreference>("key_setting_hud_display_id")?.let {
                Timber.tag(TAG).d("初始化HUD显示设置")
                refreshHudDisplayPreference(it)
            }

            // 刷新屏幕列表（HUD 屏可能晚出现 / id 变了）
            findPreference<Preference>("key_refresh_display_list")?.let {
                it.onPreferenceClickListener = Preference.OnPreferenceClickListener { _ ->
                    findPreference<ListPreference>("key_setting_hud_display_id")?.let { pref ->
                        refreshHudDisplayPreference(pref)
                        Timber.tag(TAG).i("屏幕列表:\n${HudDisplayHelper.displayReport(requireContext())}")
                        requireContext().toast("屏幕列表已刷新")
                    }
                    true
                }
            }


            val swDebug = findPreference<SwitchPreferenceCompat>("key_is_debug")
            swDebug?.let {
                Timber.tag(TAG).d("初始化调试开关")
                it.onPreferenceChangeListener = Preference.OnPreferenceChangeListener { preference, newValue ->
                    if (newValue is Boolean) {
                        Timber.tag(TAG).i("调试模式变更: $newValue")
                        AppUtils.isDebug = newValue
                    }
                    true
                }
                if (AppUtils.isDebug) {
                    it.isVisible = true
                }
            }

            findPreference<PreferenceScreen>("key_build_time")?.let {
                Timber.tag(TAG).d("初始化构建时间")
                
                // 安全地获取构建时间，如果不存在则使用当前时间
                val buildTime = try {
                    BuildConfig.BUILD_TIME_MILLIS
                } catch (e: Exception) {
                    Timber.tag(TAG).w("BUILD_TIME_MILLIS 未定义，使用当前时间")
                    System.currentTimeMillis()
                }
                
                val dateFormat = SimpleDateFormat("yyyyMMddHHmm", Locale.US)
                val buildDate: String = dateFormat.format(buildTime)
                
                // 修复：使用类级别的变量
                it.onPreferenceClickListener = Preference.OnPreferenceClickListener { preference ->
                    Timber.tag(TAG).d("点击构建时间，当前点击次数: $mClickTime")
                    
                    if (mClickTime == 0) {
                        mFirstClickTime = System.currentTimeMillis()
                    }
                    ++mClickTime
                    
                    if (mClickTime == 10) {
                        if (System.currentTimeMillis() - mFirstClickTime < 4 * 1000) {
                            Timber.tag(TAG).i("快速点击10次，显示调试选项")
                            swDebug?.isVisible = true
                        }
                        mClickTime = 0
                    } else {
                        if (System.currentTimeMillis() - mFirstClickTime > 4 * 1000) {
                            Timber.tag(TAG).d("点击超时，重置计数")
                            mClickTime = 0
                        }
                    }
                    false
                }
                it.summary = buildDate
            }
            
            // 颜色设置点击事件
            findPreference<Preference>("key_land_color_setting")?.let {
                Timber.tag(TAG).d("初始化颜色设置选项")
                it.onPreferenceClickListener = Preference.OnPreferenceClickListener { preference ->
                    Timber.tag(TAG).i("点击颜色设置选项")
                    startActivity(Intent(requireContext(), LandColorSettingActivity::class.java))
                    true
                }
            }

            // 车道图标大小
            findPreference<Preference>("key_land_icon_size_pref")?.let { pref ->
                pref.summary = "当前尺寸: ${PreferenceUtils.getLandIconSize(requireContext())}px (30-150)"
                pref.onPreferenceClickListener = Preference.OnPreferenceClickListener {
                    showIconSizeDialog()
                    true
                }
            }

            // 车道图标间距
            findPreference<Preference>("key_land_icon_spacing_pref")?.let { pref ->
                pref.summary = "当前间距: ${PreferenceUtils.getLandIconSpacing(requireContext())}px (-30到30)"
                pref.onPreferenceClickListener = Preference.OnPreferenceClickListener {
                    showIconSpacingDialog()
                    true
                }
            }
        }

        /** 车道图标大小对话框 */
        private fun showIconSizeDialog() {
            val currentSize = PreferenceUtils.getLandIconSize(requireContext())
            val dialogView = LayoutInflater.from(requireContext()).inflate(R.layout.dialog_icon_size, null)
            val seekBar = dialogView.findViewById<SeekBar>(R.id.seekBar_icon_size)
            val textValue = dialogView.findViewById<TextView>(R.id.text_size_value)

            seekBar.max = 150
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) seekBar.min = 30
            seekBar.progress = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) currentSize else currentSize - 30
            textValue.text = "${currentSize}px"

            seekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    val real = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) progress else progress + 30
                    textValue.text = "${real}px"
                }

                override fun onStartTrackingTouch(seekBar: SeekBar?) {}

                override fun onStopTrackingTouch(seekBar: SeekBar?) {
                    val p = seekBar?.progress ?: return
                    val newSize = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) p else p + 30
                    Timber.tag(TAG).i("图标大小调整完成: ${newSize}px")
                    PreferenceUtils.setLandIconSize(requireContext(), newSize)
                    findPreference<Preference>("key_land_icon_size_pref")?.summary = "当前尺寸: ${newSize}px (30-150)"
                    AmapFloatManager.refreshIconSize()
                }
            })

            AlertDialog.Builder(requireContext())
                .setTitle("车道图标大小")
                .setView(dialogView)
                .setPositiveButton("确定") { dialog, _ -> dialog.dismiss() }
                .show()
        }

        /** 车道图标间距对话框（-60 到 60，负值重叠） */
        private fun showIconSpacingDialog() {
            val currentSpacing = PreferenceUtils.getLandIconSpacing(requireContext())
            val dialogView = LayoutInflater.from(requireContext()).inflate(R.layout.dialog_icon_spacing, null)
            val seekBar = dialogView.findViewById<SeekBar>(R.id.seekBar_icon_spacing)
            val textValue = dialogView.findViewById<TextView>(R.id.text_spacing_value)

            // SeekBar 进度 0~120，中间 60 对应间距 0；实际间距 = progress - 60
            seekBar.max = 120
            seekBar.progress = (currentSpacing + 60).coerceIn(0, 120)
            textValue.text = "${currentSpacing}px"

            seekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    textValue.text = "${progress - 60}px"
                }

                override fun onStartTrackingTouch(seekBar: SeekBar?) {}

                override fun onStopTrackingTouch(seekBar: SeekBar?) {
                    val newSpacing = (seekBar?.progress ?: 60) - 60
                    Timber.tag(TAG).i("图标间距调整完成: ${newSpacing}px")
                    PreferenceUtils.setLandIconSpacing(requireContext(), newSpacing)
                    findPreference<Preference>("key_land_icon_spacing_pref")?.summary = "当前间距: ${newSpacing}px (-60到60)"
                    AmapFloatManager.refreshIconSpacing()
                }
            })

            AlertDialog.Builder(requireContext())
                .setTitle("车道图标间距")
                .setView(dialogView)
                .setPositiveButton("确定") { dialog, _ -> dialog.dismiss() }
                .show()
        }
        
        /**
         * 重新读取屏幕列表并填充"投屏屏幕ID"选项。
         * HUD 屏分辨率（840x640）和 displayId 都可能变化，这里把屏幕名/分辨率/状态都列出来。
         */
        private fun refreshHudDisplayPreference(pref: ListPreference) {
            val displays = HudDisplayHelper.listDisplays(requireContext())
            pref.entries = displays.map { display ->
                "${display.displayId} - ${display.width}x${display.height} - " +
                        "${if (display.state == Display.STATE_ON) "可用" else "不可用"} - ${display.name}"
            }.toTypedArray()
            pref.entryValues = displays.map { it.displayId.toString() }.toTypedArray()

            val current = pref.value
            if (current != null && displays.none { it.displayId.toString() == current }) {
                Timber.tag(TAG).w("保存的投屏屏幕ID=$current 已不在屏幕列表中")
            }
            pref.summary = "当前：${current ?: "未设置"}（共 ${displays.size} 块屏）"
        }

        override fun onResume() {
            super.onResume()
            Timber.tag(TAG).d("SettingFragment恢复")
            // 回到设置页时刷新一下（HUD 屏可能刚出现）
            findPreference<ListPreference>("key_setting_hud_display_id")?.let {
                refreshHudDisplayPreference(it)
            }
        }
        
        override fun onPause() {
            super.onPause()
            Timber.tag(TAG).d("SettingFragment暂停")
        }
        
        override fun onDestroy() {
            super.onDestroy()
            Timber.tag(TAG).d("SettingFragment销毁")
        }
    }
}
