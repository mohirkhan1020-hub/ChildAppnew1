package com.example.childapp.youtube;

import android.content.Context;
import android.text.TextUtils;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.bumptech.glide.Glide;
import com.bumptech.glide.load.engine.DiskCacheStrategy;
import com.example.childapp.R;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public class YouTubeVideoAdapter extends RecyclerView.Adapter<YouTubeVideoAdapter.VideoViewHolder> {

    public interface OnVideoClickListener {
        void onVideoClick(YouTubeBackend.VideoItemUi video);
    }

    private final List<YouTubeBackend.VideoItemUi> videoList = new ArrayList<>();
    private final OnVideoClickListener listener;

    public YouTubeVideoAdapter(OnVideoClickListener listener) {
        this.listener = listener;
    }

    public void setVideos(List<YouTubeBackend.VideoItemUi> items) {
        videoList.clear();
        if (items != null) {
            Set<String> seenIds = new HashSet<>();
            for (YouTubeBackend.VideoItemUi v : items) {
                if (v != null && !TextUtils.isEmpty(v.id) && seenIds.add(v.id)) {
                    videoList.add(v);
                }
            }
        }
        notifyDataSetChanged();
    }

    public void addVideos(List<YouTubeBackend.VideoItemUi> newItems) {
        if (newItems == null || newItems.isEmpty()) return;

        Set<String> existingIds = new HashSet<>();
        for (YouTubeBackend.VideoItemUi v : videoList) {
            existingIds.add(v.id);
        }

        int startPos = videoList.size();
        List<YouTubeBackend.VideoItemUi> toAdd = new ArrayList<>();
        for (YouTubeBackend.VideoItemUi v : newItems) {
            if (v != null && !TextUtils.isEmpty(v.id) && existingIds.add(v.id)) {
                toAdd.add(v);
            }
        }

        if (!toAdd.isEmpty()) {
            videoList.addAll(toAdd);
            notifyItemRangeInserted(startPos, toAdd.size());
        }
    }

    public void updateVideoPosition(String videoId, long positionMs) {
        for (int i = 0; i < videoList.size(); i++) {
            YouTubeBackend.VideoItemUi v = videoList.get(i);
            if (v.id.equals(videoId)) {
                v.lastPositionMs = positionMs;
                notifyItemChanged(i);
                break;
            }
        }
    }

    @NonNull
    @Override
    public VideoViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_youtube_feed_video, parent, false);
        return new VideoViewHolder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull VideoViewHolder holder, int position) {
        YouTubeBackend.VideoItemUi video = videoList.get(position);
        Context context = holder.itemView.getContext();

        holder.tvTitle.setText(video.title);

        StringBuilder metaBuilder = new StringBuilder();
        if (!TextUtils.isEmpty(video.channelName)) metaBuilder.append(video.channelName);
        if (video.viewCount > 0) {
            if (metaBuilder.length() > 0) metaBuilder.append(" • ");
            metaBuilder.append(YouTubeBackend.formatCount(video.viewCount)).append(" views");
        }
        if (!TextUtils.isEmpty(video.uploadDate)) {
            if (metaBuilder.length() > 0) metaBuilder.append(" • ");
            metaBuilder.append(video.uploadDate);
        }
        holder.tvMeta.setText(metaBuilder.toString());

        // ডিউরেশন ব্যাজ
        String durText = YouTubeBackend.formatDuration(video.durationSec);
        holder.tvDuration.setText(durText);
        if ("LIVE".equalsIgnoreCase(durText)) {
            holder.tvDuration.setBackgroundColor(0xFFDC2626);
        } else {
            holder.tvDuration.setBackgroundColor(0xCC000000);
        }

        // লাল ওয়াচড প্রোগ্রেস বার
        float progressFraction = video.getWatchedProgress();
        if (progressFraction > 0.02f) {
            holder.progressWatched.setVisibility(View.VISIBLE);
            holder.progressWatched.setProgress((int) (progressFraction * 1000f));
        } else {
            holder.progressWatched.setVisibility(View.GONE);
        }

        // Glide দিয়ে থাম্বনেইল লোড
        Glide.with(context)
                .load(video.thumbnailUrl)
                .diskCacheStrategy(DiskCacheStrategy.ALL)
                .centerCrop()
                .placeholder(R.drawable.bg_pin_dot_empty)
                .into(holder.ivThumb);

        // Glide দিয়ে চ্যানেল অ্যাভাটার লোড
        if (!TextUtils.isEmpty(video.avatarUrl)) {
            Glide.with(context)
                    .load(video.avatarUrl)
                    .diskCacheStrategy(DiskCacheStrategy.ALL)
                    .circleCrop()
                    .into(holder.ivAvatar);
        } else {
            holder.ivAvatar.setImageResource(R.drawable.ic_shield_parent);
        }

        holder.itemView.setOnClickListener(v -> {
            if (listener != null) {
                listener.onVideoClick(video);
            }
        });
    }

    @Override
    public int getItemCount() {
        return videoList.size();
    }

    static class VideoViewHolder extends RecyclerView.ViewHolder {
        final ImageView ivThumb;
        final ImageView ivAvatar;
        final TextView tvDuration;
        final TextView tvTitle;
        final TextView tvMeta;
        final ProgressBar progressWatched;
        final LinearLayout layoutRoot;

        VideoViewHolder(@NonNull View itemView) {
            super(itemView);
            ivThumb = itemView.findViewById(R.id.ivVideoThumb);
            ivAvatar = itemView.findViewById(R.id.ivChannelAvatar);
            tvDuration = itemView.findViewById(R.id.tvDurationBadge);
            tvTitle = itemView.findViewById(R.id.tvVideoTitle);
            tvMeta = itemView.findViewById(R.id.tvVideoMeta);
            progressWatched = itemView.findViewById(R.id.progressWatchedBar);
            layoutRoot = itemView.findViewById(R.id.layoutVideoCardRoot);
        }
    }
}
