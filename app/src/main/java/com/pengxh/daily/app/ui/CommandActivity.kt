package com.pengxh.daily.app.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.os.Bundle
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.google.android.material.card.MaterialCardView
import com.pengxh.daily.app.R
import com.pengxh.daily.app.databinding.ActivityCommandBinding
import com.pengxh.daily.app.utils.Constant
import com.pengxh.kt.lite.adapter.NormalRecyclerAdapter
import com.pengxh.kt.lite.adapter.ViewHolder
import com.pengxh.kt.lite.base.KotlinBaseActivity
import com.pengxh.kt.lite.extensions.convertColor
import com.pengxh.kt.lite.extensions.show

class CommandActivity : KotlinBaseActivity<ActivityCommandBinding>() {

    private val context = this
    private val list by lazy {
        mutableListOf(
            Triple("${Constant.COMMAND_PREFIX}${getString(R.string.cmd_action_start_task)}", getString(R.string.cmd_start_task), false),
            Triple("${Constant.COMMAND_PREFIX}${getString(R.string.cmd_action_stop_task)}", getString(R.string.cmd_stop_task), true),
            Triple("${Constant.COMMAND_PREFIX}${getString(R.string.cmd_action_start_recycle)}", getString(R.string.cmd_start_recycle), true),
            Triple("${Constant.COMMAND_PREFIX}${getString(R.string.cmd_action_stop_recycle)}", getString(R.string.cmd_stop_recycle), true),
            Triple("${Constant.COMMAND_PREFIX}${getString(R.string.cmd_action_mask_on)}", getString(R.string.cmd_mask_on), false),
            Triple("${Constant.COMMAND_PREFIX}${getString(R.string.cmd_action_mask_off)}", getString(R.string.cmd_mask_off), false),
            Triple("${Constant.COMMAND_PREFIX}${getString(R.string.cmd_action_attendance)}", getString(R.string.cmd_attendance), true),
            Triple("${Constant.COMMAND_PREFIX}${getString(R.string.cmd_action_clock_in)}", getString(R.string.cmd_clock_in), true),
            Triple("${Constant.COMMAND_PREFIX}${getString(R.string.cmd_action_status)}", getString(R.string.cmd_status), true),
            Triple("${Constant.COMMAND_PREFIX}${getString(R.string.cmd_action_screenshot)}", getString(R.string.cmd_screenshot), true)
        )
    }
    private val clipboard by lazy { getSystemService(ClipboardManager::class.java) }

    override fun initViewBinding(): ActivityCommandBinding {
        return ActivityCommandBinding.inflate(layoutInflater)
    }

    override fun setupTopBarLayout() {
        ViewCompat.setOnApplyWindowInsetsListener(binding.toolbar) { view, insets ->
            val statusBarHeight = insets.getInsets(WindowInsetsCompat.Type.statusBars()).top
            view.setPadding(0, statusBarHeight, 0, 0)
            insets
        }
        binding.toolbar.setNavigationOnClickListener { finish() }
    }

    override fun initOnCreate(savedInstanceState: Bundle?) {
        val adapter = object : NormalRecyclerAdapter<Triple<String, String, Boolean>>(
            R.layout.item_command_rv_l, list
        ) {
            override fun convertView(
                viewHolder: ViewHolder, position: Int, item: Triple<String, String, Boolean>
            ) {
                viewHolder.setText(R.id.commandView, item.first)
                    .setText(R.id.descView, item.second)
                    .setText(R.id.flagView, if (item.third) getString(R.string.cmd_has_feedback) else getString(R.string.cmd_no_feedback))

                val cardView = viewHolder.getView<MaterialCardView>(R.id.cardView)
                if (item.third) {
                    cardView.setCardBackgroundColor(R.color.ios_green.convertColor(context))
                } else {
                    cardView.setCardBackgroundColor(R.color.orange.convertColor(context))
                }
            }
        }
        binding.recyclerView.adapter = adapter
        adapter.setOnItemClickedListener(object :
            NormalRecyclerAdapter.OnItemClickedListener<Triple<String, String, Boolean>> {
            override fun onItemClicked(position: Int, item: Triple<String, String, Boolean>) {
                val cipData = ClipData.newPlainText("RemoteCommand", item.first)
                clipboard.setPrimaryClip(cipData)
                String.format(getString(R.string.cmd_copied), item.first).show(context)
            }
        })
    }

    override fun observeRequestState() {

    }

    override fun initEvent() {

    }
}
