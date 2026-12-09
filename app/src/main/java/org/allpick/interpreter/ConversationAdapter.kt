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

class ConversationAdapter(
    private val onSpeakClick: (ConversationMessage) -> Unit,
    private val onShareClick: (ConversationMessage) -> Unit
) : RecyclerView.Adapter<ConversationAdapter.MessageViewHolder>() {

    private val items = mutableListOf<ConversationMessage>()

    fun submitList(newItems: List<ConversationMessage>) {
        items.clear()
        items.addAll(newItems)
        notifyDataSetChanged()
    }

    fun addMessage(message: ConversationMessage) {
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
        private val btnReplay: ImageButton = itemView.findViewById(R.id.btnBubbleReplay)
        private val btnShare: ImageButton = itemView.findViewById(R.id.btnBubbleShare)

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
            tvOriginal.text = msg.originalText
            tvTranslated.text = msg.translatedText

            btnReplay.setOnClickListener { onSpeakClick(msg) }
            btnShare.setOnClickListener { onShareClick(msg) }
        }
    }
}
