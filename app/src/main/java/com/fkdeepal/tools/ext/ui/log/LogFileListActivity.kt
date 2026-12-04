package com.fkdeepal.tools.ext.ui.log

import android.content.Context
import android.content.Intent
import android.view.LayoutInflater
import android.view.View
import androidx.appcompat.app.AlertDialog
import com.fkdeepal.tools.ext.adapter.LogFileListAdapter
import com.fkdeepal.tools.ext.base.BaseActivity
import com.fkdeepal.tools.ext.databinding.ActivityLogFileListBinding
import com.fkdeepal.tools.ext.utils.FileUtils
import com.fkdeepal.tools.ext.utils.ShareUtils
import java.io.File

class LogFileListActivity : BaseActivity<ActivityLogFileListBinding>() {
    private val mData = arrayListOf<File>()
    private val mAdapter by lazy {
        LogFileListAdapter(mData, { file, i ->
            LogDetailActivity.startActivity(mActivity, file.path)
        },
                           { file, i ->
                               AlertDialog.Builder(mActivity)
                                   .setTitle("删除")
                                   .setMessage("确认删除吗？")
                                   .setNegativeButton("取消", { d, w ->
                                       d.dismiss()
                                   })
                                   .setPositiveButton("删除", { d, w ->
                                       d.dismiss()
                                       runCatching {
                                           file.deleteRecursively()
                                       }
                                       getData()

                                   })
                                   .setNeutralButton("分享", { d, w ->
                                       d.dismiss()
                                       runCatching {
                                       ShareUtils.shareFile(mActivity,file,"")
                                       }
                                       getData()

                                   })
                                   .show()
                           })
    }
    private val mCacheFileDir by lazy {
        FileUtils.getLogCacheDir(mActivity)
    }

    companion object {

        fun startActivity(context: Context) {
            val intent = Intent(context, LogFileListActivity::class.java)
            context.startActivity(intent)

        }
    }

    override fun initViews() {
        getData()
        mViewBinding.apply {
            rvContent.adapter = mAdapter
            tvLogPath.text = "日志目录: ${mCacheFileDir.absolutePath}"
            setOnClickListener(btnExport)
        }
    }

    /** 把缓存目录里的日志复制到外部存储（可用数据线从车机拷出来） */
    private fun exportLogs() {
        val files = mCacheFileDir.listFiles()?.filter { it.isFile }.orEmpty()
        if (files.isEmpty()) {
            showToast("还没有日志文件")
            return
        }
        val destDir = File(getExternalFilesDir(null), "log")
        if (!destDir.exists()) destDir.mkdirs()
        var ok = 0
        files.forEach { f ->
            runCatching {
                f.copyTo(File(destDir, f.name), overwrite = true)
                ok++
            }
        }
        showToast("已导出 $ok 个文件到: ${destDir.absolutePath}")
    }

    private fun showToast(msg: String) {
        android.widget.Toast.makeText(mActivity, msg, android.widget.Toast.LENGTH_LONG).show()
    }

    fun getData() {
        mData.clear()
        val files = arrayListOf<File>()
        val listFile = mCacheFileDir.listFiles()
            ?.filter { it.isFile }
        if (!listFile.isNullOrEmpty()) {
            files.addAll(listFile)
        }

        files.sortedByDescending { it.lastModified() }
        mData.addAll(files)
        mAdapter.notifyDataSetChanged()
    }

    override fun initViewBinding(layoutInflater: LayoutInflater): ActivityLogFileListBinding? {
        return ActivityLogFileListBinding.inflate(layoutInflater)
    }

    override fun onViewClick(v: View) {
        when (v) {
            mViewBinding.btnExport -> exportLogs()
        }
    }
}