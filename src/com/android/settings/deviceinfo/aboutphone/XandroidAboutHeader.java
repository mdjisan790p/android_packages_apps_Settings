/*
 * Copyright (C) 2026 Xandroid Project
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

package com.android.settings.deviceinfo.aboutphone;

import android.app.ActivityManager;
import android.app.WallpaperManager;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Point;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.Rect;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.os.Build;
import android.os.Environment;
import android.os.ParcelFileDescriptor;
import android.os.StatFs;
import android.os.SystemProperties;
import android.provider.Settings;
import android.text.TextUtils;
import android.util.Log;
import android.view.Display;
import android.view.View;
import android.view.WindowManager;
import android.widget.ImageView;
import android.widget.ProgressBar;
import android.widget.TextView;

import com.android.settings.R;
import com.android.settingslib.DeviceInfoUtils;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.Set;

/**
 * Binds live device values into the Xandroid About header
 * (res/layout/xandroid_about_header.xml): blue hero card, 2x2 spec tiles,
 * RAM/storage bars, software card. Every value is read from the
 * device at runtime; only the ROM and maintainer names are fixed.
 * Any value that cannot be read hides its row instead of showing a
 * placeholder or a guessed number.
 */
public final class XandroidAboutHeader {

    private static final String TAG = "XandroidAboutHeader";

    private XandroidAboutHeader() {
    }

    public static void bind(Context context, View root) {
        if (context == null || root == null) {
            return;
        }
        bindHero(context, root);
        bindHardwareTiles(context, root);
        bindSoftwareFooter(context, root);
    }

    private static void bindHero(Context context, View root) {
        String deviceName = Settings.Global.getString(context.getContentResolver(),
                Settings.Global.DEVICE_NAME);
        if (TextUtils.isEmpty(deviceName)) {
            deviceName = Build.MODEL;
        }
        setText(root, R.id.xandroid_about_device_name,
                prettyDeviceName(deviceName) + " \u00b7 " + prettyCodename(Build.DEVICE));

        String version = SystemProperties.get("ro.xandroid.version", "");
        String versionText = !TextUtils.isEmpty(version)
                ? "Version " + version
                : Build.DISPLAY;
        setText(root, R.id.xandroid_about_version, versionText);
        bindWallpaper(context, root);
    }

    // ---- Hero phone-frame wallpaper -------------------------------------
    // Lock screen wallpaper inside the phone frame; home wallpaper next;
    // the X outline already in the layout stays if neither is readable
    // (normal apps may be denied the lock wallpaper file on Android 12).

    private static void bindWallpaper(Context context, View root) {
        final ImageView view = root.findViewById(R.id.xandroid_about_wallpaper);
        if (view == null) {
            return;
        }
        final Context appContext = context.getApplicationContext();
        new Thread(() -> {
            final Bitmap bitmap = loadWallpaperBitmap(appContext);
            if (bitmap != null) {
                view.post(() -> {
                    view.setScaleType(ImageView.ScaleType.CENTER_CROP);
                    view.setImageBitmap(bitmap);
                });
            }
        }, "xandroid-about-wallpaper").start();
    }

    private static Bitmap loadWallpaperBitmap(Context context) {
        // Frame is 68x144dp; decode near that size, never full wallpaper.
        float density = context.getResources().getDisplayMetrics().density;
        int reqWidth = Math.max(1, Math.round(68 * density));
        int reqHeight = Math.max(1, Math.round(144 * density));
        try {
            WallpaperManager wm = WallpaperManager.getInstance(context);
            int[] flags = {WallpaperManager.FLAG_LOCK, WallpaperManager.FLAG_SYSTEM};
            for (int flag : flags) {
                Bitmap bitmap = decodeWallpaperFile(wm, flag, reqWidth, reqHeight);
                if (bitmap != null) {
                    return bitmap;
                }
            }
            try {
                Drawable drawable = wm.getDrawable();
                if (drawable != null) {
                    return drawableToBitmap(drawable, reqWidth, reqHeight);
                }
            } catch (Exception e) {
                Log.w(TAG, "wallpaper drawable read failed", e);
            }
        } catch (Exception e) {
            Log.w(TAG, "wallpaper read failed", e);
        }
        return null;
    }

    private static Bitmap decodeWallpaperFile(WallpaperManager wm, int flag,
            int reqWidth, int reqHeight) {
        ParcelFileDescriptor pfd = null;
        try {
            pfd = wm.getWallpaperFile(flag);
            if (pfd == null) {
                return null;
            }
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeFileDescriptor(pfd.getFileDescriptor(), null, bounds);
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
                return null;
            }
            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inSampleSize = calculateInSampleSize(
                    bounds.outWidth, bounds.outHeight, reqWidth, reqHeight);
            return BitmapFactory.decodeFileDescriptor(
                    pfd.getFileDescriptor(), null, options);
        } catch (Exception e) {
            // SecurityException here is expected for the lock wallpaper
            // from a normal app; caller falls through to the next source.
            Log.w(TAG, "wallpaper file read failed for flag " + flag, e);
            return null;
        } finally {
            if (pfd != null) {
                try {
                    pfd.close();
                } catch (Exception ignored) {
                }
            }
        }
    }

    private static int calculateInSampleSize(int width, int height,
            int reqWidth, int reqHeight) {
        int sampleSize = 1;
        while (height / (sampleSize * 2) >= reqHeight
                && width / (sampleSize * 2) >= reqWidth) {
            sampleSize *= 2;
        }
        return sampleSize;
    }

    private static Bitmap drawableToBitmap(Drawable drawable, int reqWidth, int reqHeight) {
        if (drawable instanceof BitmapDrawable) {
            Bitmap bitmap = ((BitmapDrawable) drawable).getBitmap();
            if (bitmap != null && !bitmap.isRecycled()) {
                // Downsample a copy so the full-size wallpaper bitmap is
                // not kept alive by the small phone frame.
                float scale = Math.max((float) reqWidth / bitmap.getWidth(),
                        (float) reqHeight / bitmap.getHeight());
                if (scale < 1f) {
                    return Bitmap.createScaledBitmap(bitmap,
                            Math.max(1, Math.round(bitmap.getWidth() * scale)),
                            Math.max(1, Math.round(bitmap.getHeight() * scale)), true);
                }
                return bitmap;
            }
        }
        int width = Math.max(1, drawable.getIntrinsicWidth());
        int height = Math.max(1, drawable.getIntrinsicHeight());
        Bitmap bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        drawable.setBounds(0, 0, canvas.getWidth(), canvas.getHeight());
        drawable.draw(canvas);
        return bitmap;
    }


    private static void bindHardwareTiles(Context context, View root) {
        // Processor: SoC model from the device, with core count.
        String soc = SystemProperties.get("ro.soc.model", "");
        if (TextUtils.isEmpty(soc) && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            soc = Build.SOC_MODEL;
        }
        if (TextUtils.isEmpty(soc)) {
            soc = Build.HARDWARE;
        }
        setText(root, R.id.xandroid_about_processor_value, socMarketingName(soc));

        // Display: real resolution + highest supported refresh rate.
        WindowManager wm = context.getSystemService(WindowManager.class);
        Display display = wm != null ? wm.getDefaultDisplay() : null;
        if (display != null) {
            Point size = new Point();
            display.getRealSize(size);
            float maxRefresh = 0f;
            for (Display.Mode mode : display.getSupportedModes()) {
                maxRefresh = Math.max(maxRefresh, mode.getRefreshRate());
            }
            if (maxRefresh > 0) {
                setText(root, R.id.xandroid_about_display_value,
                        size.x + " x " + size.y + " @" + Math.round(maxRefresh) + " Hz");
            } else {
                setText(root, R.id.xandroid_about_display_value,
                        size.x + " x " + size.y);
            }
        }

        // Battery capacity from the vendor power profile; hide if unknown.
        int batteryMah = getBatteryCapacityMah(context);
        if (batteryMah > 0) {
            setText(root, R.id.xandroid_about_battery_value, batteryMah + " mAh");
        } else {
            hide(root, R.id.xandroid_about_battery_tile);
        }

        // Rear cameras: megapixels from sensor pixel array, largest first.
        String cameraText = getRearCameraText(context);
        if (!TextUtils.isEmpty(cameraText)) {
            setText(root, R.id.xandroid_about_camera_value, cameraText);
        } else {
            hide(root, R.id.xandroid_about_camera_tile);
        }

        // RAM: total + used bar.
        ActivityManager am = context.getSystemService(ActivityManager.class);
        if (am != null) {
            ActivityManager.MemoryInfo info = new ActivityManager.MemoryInfo();
            am.getMemoryInfo(info);
            if (info.totalMem > 0) {
                long used = info.totalMem - info.availMem;
                setText(root, R.id.xandroid_about_ram_value,
                        formatUsedOfTotal(used, info.totalMem));
                setBar(root, R.id.xandroid_about_ram_bar,
                        (int) (used * 100 / info.totalMem));
            }
        }

        // Storage: used / total on /data + bar.
        try {
            StatFs stat = new StatFs(Environment.getDataDirectory().getPath());
            long total = stat.getTotalBytes();
            long free = stat.getAvailableBytes();
            if (total > 0) {
                long used = total - free;
                setText(root, R.id.xandroid_about_storage_value,
                        formatUsedOfTotal(used, total));
                setBar(root, R.id.xandroid_about_storage_bar,
                        (int) (used * 100 / total));
            }
        } catch (Exception e) {
            Log.w(TAG, "storage read failed", e);
        }
    }

    private static void bindSoftwareFooter(Context context, View root) {
        setText(root, R.id.xandroid_about_android_version_value,
                Build.VERSION.RELEASE);
        String buildNumber = SystemProperties.get("ro.build.display.id", "");
        if (TextUtils.isEmpty(buildNumber)) {
            buildNumber = Build.DISPLAY;
        }
        setText(root, R.id.xandroid_about_build_number_value, buildNumber);
        setText(root, R.id.xandroid_about_security_patch_value,
                formatSecurityPatch(Build.VERSION.SECURITY_PATCH));
        String kernel = null;
        try {
            kernel = DeviceInfoUtils.getFormattedKernelVersion(context);
        } catch (Exception e) {
            Log.w(TAG, "kernel version read failed", e);
        }
        if (TextUtils.isEmpty(kernel)) {
            kernel = System.getProperty("os.version", "");
        }
        setText(root, R.id.xandroid_about_kernel_value,
                shortenKernelVersion(kernel));
    }

    private static String formatSecurityPatch(String patch) {
        if (TextUtils.isEmpty(patch)) {
            return "";
        }
        try {
            Date date = new SimpleDateFormat("yyyy-MM-dd", Locale.US).parse(patch);
            if (date != null) {
                return new SimpleDateFormat("MMMM d, yyyy", Locale.getDefault())
                        .format(date);
            }
        } catch (ParseException e) {
            Log.w(TAG, "security patch parse failed: " + patch, e);
        }
        return patch;
    }

    private static int getBatteryCapacityMah(Context context) {
        // com.android.internal.os.PowerProfile is not public API; Settings
        // runs as a system app, reflection is the standard way ROMs read it.
        try {
            Class<?> clazz = Class.forName("com.android.internal.os.PowerProfile");
            Constructor<?> ctor = clazz.getConstructor(Context.class);
            Object profile = ctor.newInstance(context);
            Method method = clazz.getMethod("getBatteryCapacity");
            double capacity = (Double) method.invoke(profile);
            return (int) Math.round(capacity);
        } catch (Exception e) {
            Log.w(TAG, "battery capacity read failed", e);
            return 0;
        }
    }

    private static String getRearCameraText(Context context) {
        try {
            CameraManager cm = context.getSystemService(CameraManager.class);
            if (cm == null) {
                return null;
            }
            List<Integer> megapixels = new ArrayList<>();
            for (String id : cm.getCameraIdList()) {
                CameraCharacteristics chars = cm.getCameraCharacteristics(id);
                Integer facing = chars.get(CameraCharacteristics.LENS_FACING);
                if (facing == null || facing != CameraCharacteristics.LENS_FACING_BACK) {
                    continue;
                }
                Rect active = chars.get(
                        CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE);
                if (active == null) {
                    continue;
                }
                long pixels = (long) active.width() * active.height();
                int mp = (int) Math.round(pixels / 1_000_000.0);
                if (mp > 0) {
                    megapixels.add(mp);
                }
            }
            if (megapixels.isEmpty()) {
                return null;
            }
            Collections.sort(megapixels, Collections.reverseOrder());
            Set<Integer> unique = new LinkedHashSet<>(megapixels);
            StringBuilder sb = new StringBuilder();
            for (int mp : unique) {
                if (sb.length() > 0) {
                    sb.append('+');
                }
                sb.append(mp).append("MP");
            }
            return sb.toString();
        } catch (Exception e) {
            Log.w(TAG, "camera read failed", e);
            return null;
        }
    }


    // Marketing names for common SoC codes; unknown codes show as-is.
    private static String socMarketingName(String soc) {
        if (TextUtils.isEmpty(soc)) {
            return soc;
        }
        String code = soc.trim().toUpperCase(Locale.US).split("\\s+")[0];
        switch (code) {
            case "MT6765":
            case "MT6765H":
                return "Helio G37";
            case "MT6761":
                return "Helio A22";
            case "MT6762":
                return "Helio P22";
            case "MT6768":
                return "Helio G85";
            case "MT6769":
                return "Helio G80";
            case "MT6781":
                return "Helio G96";
            case "MT6785":
                return "Helio G90T";
            case "MT6833":
                return "Dimensity 700";
            case "MT6877":
                return "Dimensity 900";
            case "MT6893":
                return "Dimensity 1200";
            case "MT6983":
                return "Dimensity 9000";
            case "SM6125":
                return "Snapdragon 665";
            case "SM6225":
                return "Snapdragon 680";
            case "SM6375":
                return "Snapdragon 695";
            case "SM7325":
                return "Snapdragon 778G";
            case "SM8350":
                return "Snapdragon 888";
            case "SM8450":
                return "Snapdragon 8 Gen 1";
            case "SM8550":
                return "Snapdragon 8 Gen 2";
            case "SM8650":
                return "Snapdragon 8 Gen 3";
            case "SDM660":
                return "Snapdragon 660";
            case "SDM845":
                return "Snapdragon 845";
            default:
                return soc.trim();
        }
    }

    // Total rounded to the marketed size (3.99 -> 4, 117 -> 128),
    // shown in the bar value text like the mockup.
    private static int marketedTotalGb(long totalBytes) {
        double totalGb = totalBytes / 1073741824.0;
        int[] marketed = {2, 3, 4, 6, 8, 12, 16, 24, 32, 48, 64, 96, 128,
                192, 256, 384, 512, 1024};
        for (int size : marketed) {
            if (totalGb >= size * 0.85 && totalGb <= size * 1.02) {
                return size;
            }
        }
        return (int) Math.round(totalGb);
    }

// Bar color by used percent: <60 blue, 60-74 yellow,
    // 75-89 orange, >=90 red.
    private static int barColorForPercent(int percent) {
        if (percent >= 90) {
            return 0xFFE53935;
        } else if (percent >= 75) {
            return 0xFFF07D1A;
        } else if (percent >= 60) {
            return 0xFFF2C230;
        }
        return 0xFF4C8DFF;
    }

    // "2.6 GB of 4 GB" bar value text.
    private static String formatUsedOfTotal(long usedBytes, long totalBytes) {
        return String.format(Locale.US, "%.1f GB of %d GB",
                usedBytes / 1073741824.0, marketedTotalGb(totalBytes));
    }

    // Stock device names are often all-caps ("INFINIX HOT 30i"); title-case
    // all-caps words for the hero. Mixed/alphanumeric words ("30i") and
    // user-chosen mixed-case names are left untouched.
    private static String prettyDeviceName(String name) {
        if (TextUtils.isEmpty(name)) {
            return name;
        }
        StringBuilder sb = new StringBuilder();
        for (String word : name.trim().split("\\s+")) {
            if (sb.length() > 0) {
                sb.append(' ');
            }
            if (word.length() > 1 && word.matches("[A-Z]+")) {
                sb.append(word.charAt(0))
                        .append(word.substring(1).toLowerCase(Locale.US));
            } else {
                sb.append(word);
            }
        }
        return sb.toString();
    }

    // Build.DEVICE may repeat the brand ("Infinix-X669C"); show only the
    // codename part ("X669C") when the prefix duplicates the brand.
    private static String prettyCodename(String device) {
        if (TextUtils.isEmpty(device)) {
            return "";
        }
        int dash = device.indexOf('-');
        if (dash > 0 && dash < device.length() - 1) {
            String prefix = device.substring(0, dash);
            if (prefix.equalsIgnoreCase(Build.BRAND)
                    || prefix.equalsIgnoreCase(Build.MANUFACTURER)) {
                return device.substring(dash + 1);
            }
        }
        return device;
    }

    private static final Pattern KERNEL_VERSION_PATTERN =
            Pattern.compile("^(\\d+\\.\\d+\\.\\d+)");

    // "4.19.191-00599-ga938e9a36bef-dirty" -> "4.19.191"
    private static String shortenKernelVersion(String kernel) {
        if (TextUtils.isEmpty(kernel)) {
            return "";
        }
        Matcher matcher = KERNEL_VERSION_PATTERN.matcher(kernel.trim());
        return matcher.find() ? matcher.group(1) : kernel.trim();
    }

    private static void setText(View root, int id, String text) {
        TextView view = root.findViewById(id);
        if (view != null) {
            view.setText(text != null ? text : "");
        }
    }

    private static void setBar(View root, int id, int percent) {
        ProgressBar bar = root.findViewById(id);
        if (bar != null) {
            int clamped = Math.max(0, Math.min(100, percent));
            bar.setProgress(clamped);
            bar.setProgressTintList(
                    ColorStateList.valueOf(barColorForPercent(clamped)));
        }
    }

    private static void hide(View root, int id) {
        View view = root.findViewById(id);
        if (view != null) {
            view.setVisibility(View.GONE);
        }
    }
}
