package com.fkdeepal.tools.ext

import android.content.Context
import android.content.IntentFilter
import android.graphics.PixelFormat
import android.os.Build
import android.util.Log
import android.view.Display
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.WindowManager
import androidx.core.content.ContextCompat
import androidx.core.graphics.toColorInt
import androidx.core.text.bold
import androidx.core.text.buildSpannedString
import androidx.core.text.color
import androidx.core.text.scale
import com.fkdeepal.tools.ext.adapter.HudAmapDriveWayAdapter
import com.fkdeepal.tools.ext.bean.AmapDriveWayInfoBean
import com.fkdeepal.tools.ext.databinding.FloatHudNaviInfoBinding
import com.fkdeepal.tools.ext.event.hud.AmapNaviDriveWayEvent
import com.fkdeepal.tools.ext.event.hud.AmapNaviGuideEndEvent
import com.fkdeepal.tools.ext.event.hud.AmapNaviGuideEvent
import com.fkdeepal.tools.ext.event.hud.AmapNaviGuideInfoEvent
import com.fkdeepal.tools.ext.receiver.AmapNaviGuideReceiver
import com.fkdeepal.tools.ext.ui.decoration.HorizontalSpaceItemDecoration
import com.fkdeepal.tools.ext.ui.setting.SettingActivity
import com.fkdeepal.tools.ext.utils.AppUtils
import com.fkdeepal.tools.ext.utils.HudLayoutConfig
import com.fkdeepal.tools.ext.utils.PreferenceUtils
import com.fkdeepal.tools.ext.utils.SvgLoader
import com.jeremyliao.liveeventbus.LiveEventBus
import timber.log.Timber
import java.text.DecimalFormat
import java.text.SimpleDateFormat

object AmapFloatManager {
    var isLogEnable = false
    private var mHudFloatNaviInfoBinding: FloatHudNaviInfoBinding? = null
    private var mWindowManager: WindowManager? = null
    private var mShowing = false
    private var mSpacingItemDecoration: HorizontalSpaceItemDecoration? = null

    /** 车道行以外的高度（134 - 55），图标尺寸变化时保持这部分不变 */
    private const val BASE_HEIGHT_WITHOUT_LANES = 79

    /** 车道图标大小改了之后调用：重建列表让新尺寸生效 */
    fun refreshIconSize() {
        val adapter = mAmapDriveWayInfoAdapter ?: return
        val binding = mHudFloatNaviInfoBinding ?: return
        val iconSize = PreferenceUtils.getLandIconSize(AppUtils.appContext)
        // 车道区高度跟着图标尺寸走，否则大图标会被裁掉
        binding.rvDriverWay.post {
            runCatching {
                val lp = binding.rvDriverWay.layoutParams
                lp.height = iconSize
                binding.rvDriverWay.layoutParams = lp
                // 悬浮窗整体高度也要跟着变，否则超出部分被裁
                val rootLp = binding.root.layoutParams as? WindowManager.LayoutParams
                if (rootLp != null) {
                    rootLp.height = BASE_HEIGHT_WITHOUT_LANES + iconSize
                    mWindowManager?.updateViewLayout(binding.root, rootLp)
                }
                adapter.notifyDataSetChanged()
            }.onFailure { Timber.e(it, "refreshIconSize 失败") }
        }
    }

    /** 车道图标间距改了之后调用：换掉 ItemDecoration */
    fun refreshIconSpacing() {
        val rv = mHudFloatNaviInfoBinding?.rvDriverWay ?: return
        mSpacingItemDecoration?.let { rv.removeItemDecoration(it) }
        mSpacingItemDecoration = HorizontalSpaceItemDecoration(
            PreferenceUtils.getLandIconSpacing(AppUtils.appContext)
        )
        rv.addItemDecoration(mSpacingItemDecoration!!)
        rv.invalidateItemDecorations()
        runCatching { mAmapDriveWayInfoAdapter?.notifyDataSetChanged() }
    }

    /** 车道图标颜色改了之后调用：清 SVG 缓存并重新绑定所有图标，新颜色立即生效 */
    fun refreshIconColors() {
        SvgLoader.clearCache()
        runCatching { mAmapDriveWayInfoAdapter?.notifyDataSetChanged() }
    }

    /**
     * 把 HudLayoutConfig 里保存的位置套到当前悬浮窗上（拖完立即生效）。
     * 整个窗挪动改 LayoutParams.x/y，窗内元素挪动改 translationX/Y。
     */
    fun applyLayoutOffsets() {
        val binding = mHudFloatNaviInfoBinding ?: return
        val ctx = AppUtils.appContext

        // 整个悬浮窗
        val rootOffset = HudLayoutConfig.getOffset(ctx, HudLayoutConfig.KEY_ROOT)
        val lp = binding.root.layoutParams as? WindowManager.LayoutParams
        if (lp != null) {
            lp.x = rootOffset.x
            lp.y = rootOffset.y
            runCatching { mWindowManager?.updateViewLayout(binding.root, lp) }
        }

        // 窗内元素：可见性 + 缩放 + 位置
        applyElement(binding.rvDriverWay, HudLayoutConfig.KEY_LANES)
        applyElement(binding.layoutTurnIcon, HudLayoutConfig.KEY_TURN_ICON)
        applyElement(binding.layoutDistance, HudLayoutConfig.KEY_DISTANCE)
        applyElement(binding.layoutBottomRow, HudLayoutConfig.KEY_BOTTOM)
    }

    private fun applyElement(view: View, key: String) {
        val ctx = AppUtils.appContext

        // 可见性（关闭的元素不在 HUD 上显示）
        view.visibility = if (HudLayoutConfig.isVisible(ctx, key)) View.VISIBLE else View.GONE

        // 位置偏移
        val o = HudLayoutConfig.getOffset(ctx, key)
        view.translationX = o.x.toFloat()
        view.translationY = o.y.toFloat()

        // 缩放（整窗缩放单独由 root 的缩放系数控制，窗内元素按各自系数）
        val scale = HudLayoutConfig.getScale(ctx, key)
        view.scaleX = scale
        view.scaleY = scale

        Timber.tag("AmapFloatManager").d("元素 $key 位置(${o.x}, ${o.y}) 缩放${scale} 可见=${view.visibility == View.VISIBLE}")
    }

    /** HUD 悬浮窗是否已经挂到屏幕上（用于避免重复添加 / 判断是否已启动） */
    fun isShowing(): Boolean = mShowing && mHudFloatNaviInfoBinding != null

    private val mNaviIconArray: IntArray = intArrayOf(
        R.drawable.ic_hud_sou_1, R.drawable.ic_hud_sou_2, R.drawable.ic_hud_sou_3,
        R.drawable.ic_hud_sou_4, R.drawable.ic_hud_sou_5, R.drawable.ic_hud_sou_6,
        R.drawable.ic_hud_sou_7, R.drawable.ic_hud_sou_8, R.drawable.ic_hud_sou_9,
        R.drawable.ic_hud_sou_10, R.drawable.ic_hud_sou_11, R.drawable.ic_hud_sou_12,
        R.drawable.ic_hud_sou_13, R.drawable.ic_hud_sou_14, R.drawable.ic_hud_sou_15,
        R.drawable.ic_hud_sou_16, R.drawable.ic_hud_sou_17, R.drawable.ic_hud_sou_18,
        R.drawable.ic_hud_sou_19, R.drawable.ic_hud_sou_20, R.drawable.ic_hud_sou_21,
        R.drawable.ic_hud_sou_22, R.drawable.ic_hud_sou_23, R.drawable.ic_hud_sou_24,
        R.drawable.ic_hud_sou_25, R.drawable.ic_hud_sou_26, R.drawable.ic_hud_sou_27,
        R.drawable.ic_hud_sou_28
    )
    
    private val mAmapDriveWayInfoData = arrayListOf<AmapDriveWayInfoBean>()
    private var mAmapDriveWayInfoAdapter: HudAmapDriveWayAdapter? = null

    private val mDistanceDecimalFormat = DecimalFormat("0.#")
    private val mNaviArriveTimeDateFormat = SimpleDateFormat("HH:mm")
    private val mNextRoadEnterTextColor = "#B3FFFFFF".toColorInt()
    
    init {
        registerEvent()
    }

    var amapNaviGuideReceiver: AmapNaviGuideReceiver? = null

    /**
     * 注册监听高德广播
     */
    private fun registerAMapReceiver() {
        amapNaviGuideReceiver = AmapNaviGuideReceiver()
        val intentFilter = IntentFilter()
        intentFilter.addAction(AmapNaviGuideReceiver.ACTION_NAVI_GUIDE)
        unregisterReceiver()
        ContextCompat.registerReceiver(AppUtils.appContext, amapNaviGuideReceiver, intentFilter, ContextCompat.RECEIVER_EXPORTED)
    }

    fun unregisterReceiver() {
        try {
            amapNaviGuideReceiver?.let {
                AppUtils.appContext.unregisterReceiver(it)
            }
        } catch (e: Exception) {
            // 忽略取消注册异常
        }
    }

    fun hideHudFloat() {
        unregisterReceiver()
        mHudFloatNaviInfoBinding?.let {
            runCatching { mWindowManager?.removeView(it.root) }
        }
        mShowing = false
        mHudFloatNaviInfoBinding = null
    }

    fun registerEvent() {
        LiveEventBus.get(AmapNaviDriveWayEvent.KEY, AmapNaviDriveWayEvent::class.java)
            .observeForever { event ->
                val wayInfo = event.info
                mAmapDriveWayInfoData.clear()
                if (wayInfo.isEnable()) {
                    wayInfo.drive_way_info?.let {
                        mAmapDriveWayInfoData.addAll(it)
                    }
                }
                mAmapDriveWayInfoAdapter?.notifyDataSetChanged()
            }
            
        LiveEventBus.get(AmapNaviGuideInfoEvent.KEY, AmapNaviGuideInfoEvent::class.java)
            .observeForever { event ->
                mHudFloatNaviInfoBinding?.apply {
                    val info = event.info
                    tvIconType.visibility = View.GONE
                    val newIcon = info.newIcon
                    when (newIcon) {
                        65 -> ivIcon.setImageResource(R.drawable.ic_hud_sou_4)
                        66 -> ivIcon.setImageResource(R.drawable.ic_hud_sou_5)
                        11, 12 -> {
                            when (info.roundAboutNum) {
                                1 -> ivIcon.setImageResource(R.drawable.ic_hud_rotary_right_1)
                                2 -> ivIcon.setImageResource(R.drawable.ic_hud_rotary_right_2)
                                3 -> ivIcon.setImageResource(R.drawable.ic_hud_rotary_right_3)
                                4 -> ivIcon.setImageResource(R.drawable.ic_hud_rotary_right_4)
                                5 -> ivIcon.setImageResource(R.drawable.ic_hud_rotary_right_5)
                                6 -> ivIcon.setImageResource(R.drawable.ic_hud_rotary_right_6)
                                7 -> ivIcon.setImageResource(R.drawable.ic_hud_rotary_right_7)
                                8 -> ivIcon.setImageResource(R.drawable.ic_hud_rotary_right_8)
                                9 -> ivIcon.setImageResource(R.drawable.ic_hud_rotary_right_9)
                                10 -> ivIcon.setImageResource(R.drawable.ic_hud_rotary_right_10)
                                else -> {
                                    if (newIcon == 11) {
                                        ivIcon.setImageResource(R.drawable.ic_hud_sou_11)
                                    } else {
                                        ivIcon.setImageResource(R.drawable.ic_hud_sou_12)
                                    }
                                }
                            }
                        }
                        else -> {
                            val iconIndex = newIcon - 1
                            val iconResId = mNaviIconArray.getOrNull(iconIndex)
                            if (iconResId != null) {
                                ivIcon.setImageResource(iconResId)
                            } else {
                                ivIcon.setImageResource(R.color.transparent)
                                tvIconType.visibility = View.VISIBLE
                                tvIconType.setText(info.newIcon.toString())
                            }
                        }
                    }

                    val segRemainDis = info.segRemainDis
                    tvSegRemain.setText(buildSpannedString {
                        bold {
                            if (segRemainDis < 10) {
                                append("现在")
                            } else if (segRemainDis > 1000) {
                                append(mDistanceDecimalFormat.format(segRemainDis / 1000.0))
                            } else {
                                append((segRemainDis).toString())
                            }
                        }
                        scale(0.7f) {
                            if (segRemainDis < 10) {
                                // 什么都不添加
                            } else if (segRemainDis > 1000) {
                                append("公里")
                            } else {
                                append("米")
                            }
                            color(mNextRoadEnterTextColor) {
                                append(" 进入")
                            }
                        }
                    })
                    tvRoadName.setText(info.nextRoadName)
                    val routeRemainDis = info.routeRemainDis
                    val routeRemainTime = info.routeRemainTime
                    if (routeRemainDis > -1 && routeRemainTime > -1) {
                        if (routeRemainDis == 0 || routeRemainTime == 0) {
                            tvRemainInfo.setText("到达")
                        } else {
                            tvRemainInfo.setText("${info.routeRemainDisStr} · ${info.routeRemainTimeStr}")
                        }
                    } else {
                        tvRemainInfo.setText("")
                    }
                    val cameraSpeed = info.cameraSpeed
                    if (cameraSpeed > 0) {
                        tvCameraSpeed.setText(cameraSpeed.toString())
                        tvCameraSpeed.visibility = View.VISIBLE
                    } else {
                        tvCameraSpeed.visibility = View.GONE
                    }
                    if (routeRemainTime > 0) {
                        val endTime = System.currentTimeMillis() + routeRemainTime * 1000
                        tvArriveTime.setText("${mNaviArriveTimeDateFormat.format(endTime)}到")
                    } else {
                        tvArriveTime.setText("")
                    }
                }
            }
            
        LiveEventBus.get(AmapNaviGuideEndEvent.KEY, AmapNaviGuideEndEvent::class.java)
            .observeForever { event ->
                mHudFloatNaviInfoBinding?.apply {
                    ivIcon.setImageResource(R.color.transparent)
                    tvIconType.visibility = View.GONE
                    tvCameraSpeed.visibility = View.GONE
                    tvSegRemain.setText("")
                    tvRoadName.setText("")
                    tvRemainInfo.setText("")
                    tvArriveTime.setText("")
                }
            }
    }

    /**
     * 在 [context] 绑定的屏幕上显示 HUD 导航悬浮窗。
     *
     * context 决定窗口落在哪块屏：传 Activity 就是 Activity 所在屏；
     * 传 `appContext.createDisplayContext(display)` 就是 display 那块屏。
     * 新固件上不要再依赖"把 Activity 启动到副屏"（会被系统拒绝）。
     *
     * @return true 表示窗口添加成功
     */
    fun showFloat(context: Context, elevation: Float? = 0.001f, translationZ: Float = 0.01f): Boolean {
        hideHudFloat()
        registerAMapReceiver()

        val displayId = resolveDisplayId(context)
        Timber.i("AmapFloatManager.showFloat 目标屏幕 displayId=$displayId")

        mHudFloatNaviInfoBinding = FloatHudNaviInfoBinding.inflate(LayoutInflater.from(context))
        mWindowManager = ContextCompat.getSystemService(context, WindowManager::class.java)
        val naviInfoLayoutParams = WindowManager.LayoutParams(
            275,
            134,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        )

        naviInfoLayoutParams.apply {
            x = 0
            y = 60
        }
        mAmapDriveWayInfoAdapter = HudAmapDriveWayAdapter(mAmapDriveWayInfoData)
        mHudFloatNaviInfoBinding?.rvDriverWay?.adapter = mAmapDriveWayInfoAdapter

        // 水平排列 + 可调间距（间距用 ItemDecoration 控制，支持负值重叠）
        val layoutManager = androidx.recyclerview.widget.LinearLayoutManager(
            context, androidx.recyclerview.widget.LinearLayoutManager.HORIZONTAL, false
        )
        mHudFloatNaviInfoBinding?.rvDriverWay?.layoutManager = layoutManager
        mSpacingItemDecoration = HorizontalSpaceItemDecoration(PreferenceUtils.getLandIconSpacing(context))
        mHudFloatNaviInfoBinding?.rvDriverWay?.addItemDecoration(mSpacingItemDecoration!!)
        // 车道区高度跟随图标尺寸
        val iconSize = PreferenceUtils.getLandIconSize(context)
        mHudFloatNaviInfoBinding?.rvDriverWay?.layoutParams?.let { lp ->
            lp.height = iconSize
            mHudFloatNaviInfoBinding?.rvDriverWay?.layoutParams = lp
        }
        naviInfoLayoutParams.height = BASE_HEIGHT_WITHOUT_LANES + iconSize

        val naviInfoView = mHudFloatNaviInfoBinding!!.root

        runCatching {
            elevation?.let { naviInfoView.elevation = it }
            naviInfoView.translationZ = translationZ
        }
        naviInfoLayoutParams.gravity = Gravity.RIGHT or Gravity.BOTTOM

        // 套用用户拖动保存的位置（整个窗 + 窗内各元素）
        val rootOffset = HudLayoutConfig.getOffset(context, HudLayoutConfig.KEY_ROOT)
        naviInfoLayoutParams.x = rootOffset.x
        naviInfoLayoutParams.y = rootOffset.y
        // 整窗缩放系数
        val rootScale = HudLayoutConfig.getScale(context, HudLayoutConfig.KEY_ROOT)
        naviInfoView.scaleX = rootScale
        naviInfoView.scaleY = rootScale

        return try {
            val wm = mWindowManager
            if (wm == null) {
                Timber.e("AmapFloatManager.showFloat 拿不到 WindowManager，displayId=$displayId")
                false
            } else {
                wm.addView(naviInfoView, naviInfoLayoutParams)
                mShowing = true
                // 添加成功后立刻套用窗内元素位置
                applyLayoutOffsets()
                Timber.i("AmapFloatManager.showFloat 成功 displayId=$displayId")
                true
            }
        } catch (t: Throwable) {
            // 目标屏已被移除 / 系统不允许在该屏加窗 / 权限被回收
            mShowing = false
            mHudFloatNaviInfoBinding = null
            Timber.e(t, "AmapFloatManager.showFloat 失败 displayId=$displayId")
            false
        }
    }

    private fun resolveDisplayId(context: Context): Int {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                context.display?.displayId ?: Display.DEFAULT_DISPLAY
            } else {
                Display.DEFAULT_DISPLAY
            }
        } catch (t: Throwable) {
            Display.DEFAULT_DISPLAY
        }
    }
}
