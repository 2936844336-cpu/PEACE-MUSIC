package androidx.media3.session;

import android.os.Bundle;
import android.util.Log;

import androidx.media3.session.legacy.MediaControllerCompat;
import androidx.media3.session.legacy.MediaMetadataCompat;
import androidx.media3.session.legacy.MediaSessionCompat;

import java.lang.reflect.Field;

/**
 * ColorOS 锁屏歌词 —— Media3 平台会话访问入口（包内访问，非反射第三方私有 API）。
 *
 * 背景：Media3 1.7.0 的 androidx MediaMetadata.equals() 不比较 extras，
 * 仅改 MediaItem.extras 里的 lyricInfo 不会触发平台 metadata 更新。
 * 因此放到 androidx.media3.session 包内，通过公开的 getImpl().getSessionCompat()
 * 拿到 compat 会话，直接 setMetadata 写平台 MediaSession。
 *
 * 写回时复制当前平台 metadata 的完整 Bundle（保留标题/歌手/封面 bitmap/URI/评分等
 * 所有宿主字段与未知 key），只覆盖 lyricInfo，避免丢封面或破坏媒体卡。
 */
public final class PlatformLyricsAccess {
    private static final String TAG = "ColorOsLyric";
    /** ColorOS 协议约定的 metadata key */
    public static final String KEY_LYRIC_INFO = "lyricInfo";
    /** 完整候选 metadata Parcel 上限，超过则放弃写入（原 metadata 保持不变 fail-open） */
    private static final int MAX_PARCEL_BYTES = 512 * 1024;

    private PlatformLyricsAccess() {}

    /**
     * 把 lyricInfo JSON 写入平台会话 metadata。
     * @return true 写入成功；false 会话不可用/超限/异常
     */
    public static boolean publish(MediaSession session, String json) {
        if (session == null || json == null) return false;
        try {
            MediaSessionCompat compat = session.getImpl().getSessionCompat();
            if (compat == null) { Log.w(TAG, "compat session null"); return false; }

            Bundle host = currentBundle(compat);
            Bundle next = new Bundle(host);          // 完整复制宿主字段
            next.putString(KEY_LYRIC_INFO, json);    // 只覆盖 lyricInfo

            if (!underParcelLimit(next)) {
                Log.w(TAG, "payload too large, skip publish");
                return false;
            }
            compat.setMetadata(buildFrom(next));
            Log.d(TAG, "publish lyricInfo len=" + json.length());
            return true;
        } catch (Throwable t) {
            Log.w(TAG, "publish failed: " + t);
            return false;
        }
    }

    /** 清除 lyricInfo（切歌/无歌词/关闭锁屏歌词），恢复干净宿主 metadata */
    public static boolean clear(MediaSession session) {
        if (session == null) return false;
        try {
            MediaSessionCompat compat = session.getImpl().getSessionCompat();
            if (compat == null) return false;
            Bundle host = currentBundle(compat);
            if (!host.containsKey(KEY_LYRIC_INFO)) return true; // 本来就没有
            Bundle next = new Bundle(host);
            next.remove(KEY_LYRIC_INFO);
            compat.setMetadata(buildFrom(next));
            Log.d(TAG, "cleared lyricInfo");
            return true;
        } catch (Throwable t) {
            Log.w(TAG, "clear failed: " + t);
            return false;
        }
    }

    /** 当前平台会话是否仍带有 lyricInfo（用于宿主替换 metadata 后判断是否需要补回） */
    public static boolean hasLyricInfo(MediaSession session) {
        if (session == null) return false;
        try {
            MediaSessionCompat compat = session.getImpl().getSessionCompat();
            if (compat == null) return false;
            return currentBundle(compat).containsKey(KEY_LYRIC_INFO);
        } catch (Throwable t) {
            return false;
        }
    }

    /** 读取当前平台 metadata 的底层 Bundle，失败返回空 Bundle */
    private static Bundle currentBundle(MediaSessionCompat compat) {
        try {
            MediaControllerCompat controller = compat.getController();
            if (controller != null) {
                MediaMetadataCompat md = controller.getMetadata();
                if (md != null && md.getBundle() != null) return md.getBundle();
            }
        } catch (Throwable ignored) {}
        return new Bundle();
    }

    /** 用完整 Bundle 构造 MediaMetadataCompat（Builder 无整体载入 API，取私有 bundle 字段写入） */
    private static MediaMetadataCompat buildFrom(Bundle src) throws Exception {
        MediaMetadataCompat.Builder b = new MediaMetadataCompat.Builder();
        Field f = MediaMetadataCompat.Builder.class.getDeclaredField("bundle");
        f.setAccessible(true);
        Bundle dst = (Bundle) f.get(b);
        dst.clear();
        dst.putAll(src);
        return b.build();
    }

    private static boolean underParcelLimit(Bundle b) {
        try {
            android.os.Parcel p = android.os.Parcel.obtain();
            try {
                b.writeToParcel(p, 0);
                return p.dataSize() <= MAX_PARCEL_BYTES;
            } finally {
                p.recycle();
            }
        } catch (Throwable t) {
            return true; // 测量失败则放行，由系统自行裁决
        }
    }
}
