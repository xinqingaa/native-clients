package dev.nativeclients.harbor.feature.community

import android.os.Bundle
import android.view.View
import androidx.fragment.app.Fragment
import dev.nativeclients.harbor.feature.community.databinding.FragmentCommunityBinding

class CommunityFragment : Fragment(R.layout.fragment_community) {
    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val binding = FragmentCommunityBinding.bind(view)
        binding.segments.setOnCheckedChangeListener { _, checked ->
            val message = if (checked == R.id.video) R.string.community_video_empty else R.string.community_feed_empty
            binding.empty.setText(message)
        }
    }
}
