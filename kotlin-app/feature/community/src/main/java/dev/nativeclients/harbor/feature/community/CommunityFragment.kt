package dev.nativeclients.harbor.feature.community

import android.graphics.Typeface
import android.os.Bundle
import android.view.View
import androidx.fragment.app.Fragment
import dev.nativeclients.harbor.feature.community.databinding.FragmentCommunityBinding

class CommunityFragment : Fragment(R.layout.fragment_community) {
    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val binding = FragmentCommunityBinding.bind(view)
        binding.segments.setOnCheckedChangeListener { _, checked -> binding.render(checked) }
        binding.render(binding.segments.checkedRadioButtonId)
    }

    private fun FragmentCommunityBinding.render(checked: Int) {
        val videoSelected = checked == R.id.video
        feed.setTypeface(Typeface.DEFAULT, if (videoSelected) Typeface.NORMAL else Typeface.BOLD)
        video.setTypeface(Typeface.DEFAULT, if (videoSelected) Typeface.BOLD else Typeface.NORMAL)
        empty.setText(if (videoSelected) R.string.community_video_empty else R.string.community_feed_empty)
    }
}
