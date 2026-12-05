package com.zmd.charge.settings

import android.content.Context
import android.util.AttributeSet
import android.view.View
import androidx.preference.Preference
import androidx.preference.PreferenceViewHolder
import com.zmd.charge.R

/**
 * 设置页顶部的品牌区。
 *
 * 之所以要在这里手动补状态栏高度：主题是 NoActionBar，PreferenceFragment 的内容
 * 会从 y=0 开始画，不补的话标题会被状态栏压住（实测被压掉一半）。
 */
class EndfieldHeaderPreference(context: Context, attrs: AttributeSet? = null) : Preference(context, attrs) {

    init {
        layoutResource = R.layout.pref_header
        isSelectable = false
    }

    override fun onBindViewHolder(holder: PreferenceViewHolder) {
        super.onBindViewHolder(holder)
        val root: View = holder.itemView
        val res = root.resources
        val id = res.getIdentifier("status_bar_height", "dimen", "android")
        val statusH = if (id > 0) res.getDimensionPixelSize(id) else 0
        val baseTop = (14f * res.displayMetrics.density).toInt()
        if (root.paddingTop != baseTop + statusH) {
            root.setPadding(
                root.paddingLeft,
                baseTop + statusH,
                root.paddingRight,
                root.paddingBottom
            )
        }
    }
}
