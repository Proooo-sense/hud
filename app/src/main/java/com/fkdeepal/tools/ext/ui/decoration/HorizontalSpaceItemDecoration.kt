package com.fkdeepal.tools.ext.ui.decoration

import android.graphics.Rect
import android.view.View
import androidx.recyclerview.widget.RecyclerView

/**
 * 车道图标水平间距。
 * 每个图标左右各留 spacing/2，首尾对称，保证任意相邻两个图标之间的间距完全一致
 * （包括第 1↔2 与 2↔3、3↔4 …），负间距重叠时首项也不会和其他项不一致。
 */
class HorizontalSpaceItemDecoration(private val horizontalSpaceWidth: Int) : RecyclerView.ItemDecoration() {

    override fun getItemOffsets(outRect: Rect, view: View, parent: RecyclerView, state: RecyclerView.State) {
        super.getItemOffsets(outRect, view, parent, state)

        val position = parent.getChildAdapterPosition(view)
        val count = parent.adapter?.itemCount ?: 0

        // 单个图标左右各分一半间距
        val half = horizontalSpaceWidth / 2
        outRect.left = half
        outRect.right = half

        // 首尾项外侧不再额外留间距，避免整组图标被整体挤偏
        if (position == 0) outRect.left = 0
        if (position == count - 1) outRect.right = 0

        outRect.top = 0
        outRect.bottom = 0
    }
}
