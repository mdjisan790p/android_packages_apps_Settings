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
import android.content.Context;
import android.graphics.Point;
import android.graphics.Rect;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.os.Build;
import android.os.Environment;
import android.os.StatFs;
import android.os.SystemProperties;
import android.provider.Settings;
import android.text.TextUtils;
import android.util.Log;
import android.view.Display;
import android.view.View;
import android.view.WindowManager;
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
 * (res/layout/xandroid_about_header.xml): hero glass card, spec chips,
 * RAM/storage rings, software card. Every value is read from the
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
                        Math.round(maxRefresh) + " Hz");
                setText(root, R.id.xandroid_about_display_sublabel,
                        size.x + " x " + size.y);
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
                setText(root, R.id.xandroid_about_ram_total,
                        marketedTotalGb(info.totalMem) + " GB");
                setText(root, R.id.xandroid_about_ram_used,
                        formatUsedGb(used) + " used");
                setRing(root, R.id.xandroid_about_ram_ring,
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
                setText(root, R.id.xandroid_about_storage_total,
                        marketedTotalGb(total) + " GB");
                setText(root, R.id.xandroid_about_storage_used,
                        formatUsedGb(used) + " used");
                setRing(root, R.id.xandroid_about_storage_ring,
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
    // shown in the ring center like the mockup.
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

    // "2.7 GB" used text under the ring label.
    private static String formatUsedGb(long usedBytes) {
        return String.format(Locale.US, "%.1f GB", usedBytes / 1073741824.0);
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

    private static void setRing(View root, int id, int percent) {
        XandroidRingView ring = root.findViewById(id);
        if (ring != null) {
            ring.setPercent(percent);
        }
    }

    private static void hide(View root, int id) {
        View view = root.findViewById(id);
        if (view != null) {
            view.setVisibility(View.GONE);
        }
    }
}
