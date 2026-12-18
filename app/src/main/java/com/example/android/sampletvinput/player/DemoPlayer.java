/*
 * Copyright 2016 The Android Open Source Project.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.example.android.sampletvinput.player;

import android.content.Context;
import android.media.PlaybackParams;
import android.media.tv.TvTrackInfo;
import android.net.Uri;
import android.os.Build;
import android.util.Log;
import android.view.Surface;
import androidx.annotation.NonNull;
import androidx.annotation.OptIn;
import androidx.annotation.RequiresApi;
import androidx.media3.common.C;
import androidx.media3.common.Format;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.PlaybackParameters;
import androidx.media3.common.Player;
import androidx.media3.common.TrackGroup;
import androidx.media3.common.TrackSelectionOverride;
import androidx.media3.common.TrackSelectionParameters;
import androidx.media3.common.Tracks;
import androidx.media3.common.VideoSize;
import androidx.media3.common.text.Cue;
import androidx.media3.common.text.CueGroup;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.exoplayer.DefaultRenderersFactory;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.mediacodec.MediaCodecInfo;
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector;
import androidx.media3.exoplayer.video.MediaCodecVideoDecoderException;
import com.google.android.media.tv.companionlibrary.TvPlayer;
import com.google.android.media.tv.companionlibrary.utils.TvContractUtils;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * A wrapper around Media3 {@link ExoPlayer} that implements {@link TvPlayer}.
 */
@OptIn(markerClass = UnstableApi.class)
public class DemoPlayer implements Player.Listener, TvPlayer {
    private static final String TAG = "DemoPlayer";

    /** A listener for core events. */
    public interface Listener {
        void onStateChanged(boolean playWhenReady, int playbackState);

        void onError(Exception e);

        void onVideoSizeChanged(
                int width, int height, int unappliedRotationDegrees, float pixelWidthHeightRatio);
    }

    /** A listener for receiving notifications of timed text. */
    public interface CaptionListener {
        void onCues(List<Cue> cues);
    }

    public static final int TRACK_DISABLED = -1;

    public static final int TYPE_AUDIO = TvTrackInfo.TYPE_AUDIO;
    public static final int TYPE_VIDEO = TvTrackInfo.TYPE_VIDEO;
    public static final int TYPE_TEXT = TvTrackInfo.TYPE_SUBTITLE;

    private static final float DEFAULT_PLAYBACK_SPEED = 1.0f;
    private static final Set<String> EXCLUDED_DECODERS = ConcurrentHashMap.newKeySet();

    private final Context context;
    private final CopyOnWriteArrayList<Listener> listeners;
    private final List<TvPlayer.Callback> mTvPlayerCallbacks;
    private final MediaItem mediaItem;

    private ExoPlayer player;
    private CaptionListener captionListener;
    private Surface surface;
    private float volume = 1.0f;
    private float playbackSpeed = DEFAULT_PLAYBACK_SPEED;
    private boolean started;

    public DemoPlayer(Context context, int videoType, Uri videoUrl) {
        this.context = context.getApplicationContext();
        listeners = new CopyOnWriteArrayList<>();
        mTvPlayerCallbacks = new CopyOnWriteArrayList<>();

        MediaItem.Builder itemBuilder = new MediaItem.Builder().setUri(videoUrl);
        switch (videoType) {
            case TvContractUtils.SOURCE_TYPE_MPEG_DASH:
                itemBuilder.setMimeType(MimeTypes.APPLICATION_MPD);
                break;
            case TvContractUtils.SOURCE_TYPE_HLS:
                itemBuilder.setMimeType(MimeTypes.APPLICATION_M3U8);
                break;
            case TvContractUtils.SOURCE_TYPE_SS:
                itemBuilder.setMimeType(MimeTypes.APPLICATION_SS);
                break;
            case TvContractUtils.SOURCE_TYPE_HTTP_PROGRESSIVE:
            default:
                break;
        }
        mediaItem = itemBuilder.build();
        player = buildExoPlayer();
    }

    private ExoPlayer buildExoPlayer() {
        DefaultRenderersFactory renderersFactory =
                new DefaultRenderersFactory(context).setEnableDecoderFallback(true);
        if (!EXCLUDED_DECODERS.isEmpty()) {
            renderersFactory.setMediaCodecSelector(
                    (mimeType, requiresSecureDecoder, requiresTunnelingDecoder) -> {
                        List<MediaCodecInfo> decoders =
                                MediaCodecSelector.DEFAULT.getDecoderInfos(
                                        mimeType, requiresSecureDecoder, requiresTunnelingDecoder);
                        List<MediaCodecInfo> filtered = new ArrayList<>(decoders.size());
                        for (MediaCodecInfo info : decoders) {
                            if (!EXCLUDED_DECODERS.contains(info.name)) {
                                filtered.add(info);
                            }
                        }
                        return filtered.isEmpty() ? decoders : filtered;
                    });
        }
        ExoPlayer exoPlayer = new ExoPlayer.Builder(context, renderersFactory).build();
        exoPlayer.addListener(this);
        // Disable text initially.
        exoPlayer.setTrackSelectionParameters(
                exoPlayer.getTrackSelectionParameters()
                        .buildUpon()
                        .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                        .build());
        return exoPlayer;
    }

    public void addListener(Listener listener) {
        listeners.add(listener);
    }

    public void removeListener(Listener listener) {
        listeners.remove(listener);
    }

    public void setCaptionListener(CaptionListener listener) {
        captionListener = listener;
    }

    @Override
    public void registerCallback(TvPlayer.Callback callback) {
        mTvPlayerCallbacks.add(callback);
    }

    @Override
    public void unregisterCallback(TvPlayer.Callback callback) {
        mTvPlayerCallbacks.remove(callback);
    }

    public void prepare() {
        player.setMediaItem(mediaItem);
        player.prepare();
    }

    public void stop() {
        player.stop();
    }

    public void release() {
        player.removeListener(this);
        player.release();
    }

    public void setPlayWhenReady(boolean playWhenReady) {
        player.setPlayWhenReady(playWhenReady);
    }

    @Override
    public void setSurface(Surface surface) {
        this.surface = surface;
        player.setVideoSurface(surface);
    }

    @Override
    public void setVolume(float volume) {
        this.volume = volume;
        player.setVolume(volume);
    }

    @Override
    public void seekTo(long positionMs) {
        player.seekTo(positionMs);
    }

    @Override
    public long getCurrentPosition() {
        return player.getCurrentPosition();
    }

    @Override
    public long getDuration() {
        return player.getDuration();
    }

    @Override
    public void pause() {
        player.setPlayWhenReady(false);
        for (TvPlayer.Callback callback : mTvPlayerCallbacks) {
            callback.onPaused();
        }
    }

    @Override
    public void play() {
        player.setPlayWhenReady(true);
        for (TvPlayer.Callback callback : mTvPlayerCallbacks) {
            if (!started) {
                callback.onStarted();
            } else {
                callback.onResumed();
            }
        }
        started = true;
    }

    @Override
    @RequiresApi(api = Build.VERSION_CODES.M)
    public void setPlaybackParams(PlaybackParams params) {
        if (params != null && params.getSpeed() > 0f) {
            playbackSpeed = params.getSpeed();
            player.setPlaybackParameters(new PlaybackParameters(playbackSpeed));
        }
    }

    public float getPlaybackSpeed() {
        return playbackSpeed;
    }

    private static int toMedia3TrackType(int tvTrackType) {
        switch (tvTrackType) {
            case TYPE_AUDIO:
                return C.TRACK_TYPE_AUDIO;
            case TYPE_VIDEO:
                return C.TRACK_TYPE_VIDEO;
            case TYPE_TEXT:
                return C.TRACK_TYPE_TEXT;
            default:
                return C.TRACK_TYPE_UNKNOWN;
        }
    }

    private List<TrackEntry> getTrackEntries(int tvTrackType) {
        int media3Type = toMedia3TrackType(tvTrackType);
        List<TrackEntry> result = new ArrayList<>();
        Tracks tracks = player.getCurrentTracks();
        for (Tracks.Group group : tracks.getGroups()) {
            if (group.getType() == media3Type) {
                TrackGroup mediaTrackGroup = group.getMediaTrackGroup();
                for (int i = 0; i < group.length; i++) {
                    result.add(new TrackEntry(mediaTrackGroup, i, group.getTrackFormat(i),
                            group.isTrackSelected(i)));
                }
            }
        }
        return result;
    }

    public int getTrackCount(int tvTrackType) {
        return getTrackEntries(tvTrackType).size();
    }

    public Format getTrackFormat(int tvTrackType, int index) {
        List<TrackEntry> entries = getTrackEntries(tvTrackType);
        if (index >= 0 && index < entries.size()) {
            return entries.get(index).format;
        }
        return null;
    }

    public int getSelectedTrack(int tvTrackType) {
        List<TrackEntry> entries = getTrackEntries(tvTrackType);
        for (int i = 0; i < entries.size(); i++) {
            if (entries.get(i).selected) {
                return i;
            }
        }
        return TRACK_DISABLED;
    }

    public void setSelectedTrack(int tvTrackType, int index) {
        int media3Type = toMedia3TrackType(tvTrackType);
        TrackSelectionParameters.Builder paramsBuilder =
                player.getTrackSelectionParameters().buildUpon();
        if (index == TRACK_DISABLED) {
            paramsBuilder.setTrackTypeDisabled(media3Type, true);
        } else {
            paramsBuilder.setTrackTypeDisabled(media3Type, false);
            List<TrackEntry> entries = getTrackEntries(tvTrackType);
            if (index >= 0 && index < entries.size()) {
                TrackEntry entry = entries.get(index);
                paramsBuilder.setOverrideForType(
                        new TrackSelectionOverride(entry.trackGroup, entry.trackIndex));
            }
        }
        player.setTrackSelectionParameters(paramsBuilder.build());
    }

    @Override
    public void onPlaybackStateChanged(int playbackState) {
        boolean playWhenReady = player.getPlayWhenReady();
        for (Listener listener : listeners) {
            listener.onStateChanged(playWhenReady, playbackState);
        }
        if (playbackState == Player.STATE_ENDED) {
            for (TvPlayer.Callback callback : mTvPlayerCallbacks) {
                callback.onCompleted();
            }
        }
    }

    @Override
    public void onPlayWhenReadyChanged(boolean playWhenReady, int reason) {
        int playbackState = player.getPlaybackState();
        for (Listener listener : listeners) {
            listener.onStateChanged(playWhenReady, playbackState);
        }
    }

    @Override
    public void onPlayerError(@NonNull PlaybackException error) {
        Throwable cause = error.getCause();
        if (cause instanceof MediaCodecVideoDecoderException) {
            MediaCodecInfo codecInfo = ((MediaCodecVideoDecoderException) cause).codecInfo;
            if (codecInfo != null && EXCLUDED_DECODERS.add(codecInfo.name)) {
                Log.w(TAG, "Video decoder " + codecInfo.name + " failed, retrying with fallback");
                long positionMs = Math.max(0, player.getCurrentPosition());
                boolean playWhenReady = player.getPlayWhenReady();
                player.removeListener(this);
                player.release();
                player = buildExoPlayer();
                player.setVideoSurface(surface);
                player.setVolume(volume);
                if (playbackSpeed != DEFAULT_PLAYBACK_SPEED) {
                    player.setPlaybackParameters(new PlaybackParameters(playbackSpeed));
                }
                player.setMediaItem(mediaItem, positionMs);
                player.setPlayWhenReady(playWhenReady);
                player.prepare();
                return;
            }
        }
        for (Listener listener : listeners) {
            listener.onError(error);
        }
        for (TvPlayer.Callback callback : mTvPlayerCallbacks) {
            callback.onError(error);
        }
    }

    @Override
    public void onVideoSizeChanged(@NonNull VideoSize videoSize) {
        for (Listener listener : listeners) {
            listener.onVideoSizeChanged(
                    videoSize.width,
                    videoSize.height,
                    0,
                    videoSize.pixelWidthHeightRatio);
        }
    }

    @Override
    public void onCues(@NonNull CueGroup cueGroup) {
        if (captionListener != null) {
            captionListener.onCues(cueGroup.cues);
        }
    }

    private static final class TrackEntry {
        final TrackGroup trackGroup;
        final int trackIndex;
        final Format format;
        final boolean selected;

        TrackEntry(TrackGroup trackGroup, int trackIndex, Format format, boolean selected) {
            this.trackGroup = trackGroup;
            this.trackIndex = trackIndex;
            this.format = format;
            this.selected = selected;
        }
    }
}
