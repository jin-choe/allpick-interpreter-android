package org.allpick.interpreter

import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButton

class ConversationAdapter(
    private val onSpeakNormalClick: (ConversationMessage) -> Unit,
    private val onSpeakSlowClick: (ConversationMessage) -> Unit,
    private val onFullscreenClick: (ConversationMessage) -> Unit,
    private val onShareClick: (ConversationMessage) -> Unit,
    private val onEditOriginalClick: (ConversationMessage) -> Unit,
    private val onRetryFailedClick: (ConversationMessage) -> Unit
) : RecyclerView.Adapter<ConversationAdapter.MessageViewHolder>() {

    private val items = mutableListOf<ConversationMessage>()

    fun submitList(newItems: List<ConversationMessage>) {
        items.clear()
        items.addAll(newItems)
        notifyDataSetChanged()
    }

    fun addOrReplaceMessage(message: ConversationMessage, replaceId: Long? = null) {
        if (replaceId != null) {
            val idx = items.indexOfFirst { it.id == replaceId }
            if (idx >= 0) {
                items[idx] = message
                notifyItemChanged(idx)
                return
            }
        }
        items.add(message)
        notifyItemInserted(items.lastIndex)
    }

    fun clearAll() {
        items.clear()
        notifyDataSetChanged()
    }

    fun currentItems(): List<ConversationMessage> = items.toList()

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): MessageViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_message_bubble, parent, false)
        return MessageViewHolder(view)
    }

    override fun onBindViewHolder(holder: MessageViewHolder, position: Int) {
        holder.bind(items[position])
    }

    override fun getItemCount(): Int = items.size

    inner class MessageViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val wrapper: LinearLayout = itemView.findViewById(R.id.bubbleRowWrapper)
        private val card: LinearLayout = itemView.findViewById(R.id.bubbleCard)
        private val tvLangTag: TextView = itemView.findViewById(R.id.tvBubbleLangTag)
        private val tvOriginal: TextView = itemView.findViewById(R.id.tvBubbleOriginal)
        private val tvTranslated: TextView = itemView.findViewById(R.id.tvBubbleTranslated)
        private val tvPronunciation: TextView = itemView.findViewById(R.id.tvBubblePronunciation)
        private val btnReplay: ImageButton = itemView.findViewById(R.id.btnBubbleReplay)
        private val btnSlow: TextView = itemView.findViewById(R.id.btnBubbleSlow)
        private val btnExpand: ImageButton = itemView.findViewById(R.id.btnBubbleExpand)
        private val btnShare: ImageButton = itemView.findViewById(R.id.btnBubbleShare)
        private val btnRetry: MaterialButton = itemView.findViewById(R.id.btnBubbleRetry)

        fun bind(msg: ConversationMessage) {
            val isSideA = msg.side == SpeakerSide.A
            wrapper.gravity = if (isSideA) Gravity.END else Gravity.START
            card.setBackgroundResource(
                if (isSideA) R.drawable.bg_bubble_side_a else R.drawable.bg_bubble_side_b
            )
            tvLangTag.text = "${msg.sourceLang.flag} ${msg.sourceLang.labelForUi()} → ${msg.targetLang.flag} ${msg.targetLang.labelForUi()}"
            tvLangTag.setTextColor(
                ContextCompat.getColor(
                    itemView.context,
                    if (isSideA) R.color.side_a_primary else R.color.side_b_primary
                )
            )
            tvOriginal.text = "${msg.originalText} ✏️"
            tvOriginal.setOnClickListener { onEditOriginalClick(msg) }

            if (msg.isFailed) {
                tvTranslated.text = msg.failureReason.ifBlank {
                    itemView.context.getString(R.string.err_translate_failed)
                }
                tvTranslated.setTextColor(ContextCompat.getColor(itemView.context, R.color.recording_red))
                tvPronunciation.visibility = View.GONE
                btnReplay.visibility = View.GONE
                btnSlow.visibility = View.GONE
                btnExpand.visibility = View.GONE
                btnShare.visibility = View.GONE
                btnRetry.visibility = View.VISIBLE
                btnRetry.setOnClickListener { onRetryFailedClick(msg) }
            } else {
                tvTranslated.text = msg.translatedText
                tvTranslated.setTextColor(ContextCompat.getColor(itemView.context, R.color.text_primary))
                if (msg.pronunciation.isNotBlank()) {
                    tvPronunciation.visibility = View.VISIBLE
                    tvPronunciation.text = "🔤 ${msg.pronunciation}"
                } else {
                    tvPronunciation.visibility = View.GONE
                }
                btnReplay.visibility = View.VISIBLE
                btnSlow.visibility = View.VISIBLE
                btnExpand.visibility = View.VISIBLE
                btnShare.visibility = View.VISIBLE
                btnRetry.visibility = View.GONE

                btnReplay.setOnClickListener { onSpeakNormalClick(msg) }
                btnSlow.setOnClickListener { onSpeakSlowClick(msg) }
                btnExpand.setOnClickListener { onFullscreenClick(msg) }
                btnShare.setOnClickListener { onShareClick(msg) }
            }
        }
    }
}
