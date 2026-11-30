package com.example.pushctl;

import android.annotation.SuppressLint;
import android.annotation.TargetApi;
import android.content.Context;
import android.graphics.Color;
import android.os.Build;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import androidx.core.app.NotificationCompat;
import androidx.core.app.NotificationCompat.Action;
import androidx.core.app.NotificationCompat.Metric;
import androidx.core.app.NotificationCompat.MetricStyle;
import androidx.core.app.NotificationCompat.ProgressStyle;
import androidx.core.graphics.drawable.IconCompat;
import com.pushctl.sdk.PushctlAndroidNotificationActionOptions;
import com.pushctl.sdk.PushctlNotification;
import com.pushctl.sdk.PushctlNotificationActionCustomizer;
import com.pushctl.sdk.PushctlNotificationButton;
import com.pushctl.sdk.PushctlNotificationCustomizer;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import java.time.DateTimeException;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;

/** Optional application code. Compile the app with API 37 and AndroidX Core 1.19.1 or later. */
public final class Android17NotificationCustomizer implements PushctlNotificationCustomizer, PushctlNotificationActionCustomizer {
    private final Context context;

    public Android17NotificationCustomizer(Context context) {
        this.context = context.getApplicationContext();
    }

    @Override
    public void customize(PushctlNotification notification, NotificationCompat.Builder builder) {
        JSONObject options = notification.getAndroidOptions().toJson();
        if (Build.VERSION.SDK_INT >= 37) {
            JSONArray semanticText = options.optJSONArray("semantic_text");
            if (semanticText != null && semanticText.length() > 0) {
                CharSequence styledBody = Api37.semanticText(semanticText);
                if (styledBody.length() > 0) builder.setContentText(styledBody);
            }
        }

        JSONObject style = options.optJSONObject("style");
        if (style == null) return;
        try {
            if (Build.VERSION.SDK_INT >= 37 && "metric".equals(style.optString("type"))) {
                builder.setStyle(Api37.metricStyle(style));
            } else if (Build.VERSION.SDK_INT >= 36 && "progress".equals(style.optString("type"))) {
                JSONObject progress = options.optJSONObject("progress");
                if (progress != null) builder.setStyle(Api36.progressStyle(context, style, progress));
            }
        } catch (JSONException | IllegalArgumentException | DateTimeException invalidPresentation) {
            // Keep the ordinary text and progress already configured by Pushctl.
        }
    }

    @Override
    public void customize(PushctlNotification notification, PushctlNotificationButton button, Action.Builder builder) {
        PushctlAndroidNotificationActionOptions options = button.getAndroidOptions();
        if (Build.VERSION.SDK_INT >= 37 && options != null) Api37.customizeAction(options, builder);
    }

    @TargetApi(36)
    private static final class Api36 {
        static ProgressStyle progressStyle(Context context, JSONObject style, JSONObject progress) throws JSONException {
            int maximum = progress.getInt("max");
            int current = progress.optInt("current");
            if (maximum <= 0 || current < 0 || current > maximum) throw new IllegalArgumentException("Invalid progress range");

            List<ProgressStyle.Segment> segments = segments(style.optJSONArray("segments"), maximum);
            List<ProgressStyle.Point> points = points(style.optJSONArray("points"), maximum);
            ProgressStyle nativeStyle = new ProgressStyle()
                .setProgressSegments(segments)
                .setProgressPoints(points)
                .setProgress(current)
                .setProgressIndeterminate(progress.optBoolean("indeterminate"));
            if (style.has("styled_by_progress")) nativeStyle.setStyledByProgress(style.getBoolean("styled_by_progress"));

            IconCompat tracker = localIcon(context, style.optString("tracker_icon"));
            IconCompat start = localIcon(context, style.optString("start_icon"));
            IconCompat end = localIcon(context, style.optString("end_icon"));
            if (tracker != null) nativeStyle.setProgressTrackerIcon(tracker);
            if (start != null) nativeStyle.setProgressStartIcon(start);
            if (end != null) nativeStyle.setProgressEndIcon(end);
            return nativeStyle;
        }

        static List<ProgressStyle.Segment> segments(JSONArray items, int maximum) throws JSONException {
            List<ProgressStyle.Segment> segments = new ArrayList<>();
            if (items == null || items.length() == 0) {
                segments.add(new ProgressStyle.Segment(maximum));
                return segments;
            }

            long total = 0;
            for (int index = 0; index < items.length(); index++) {
                JSONObject item = items.getJSONObject(index);
                int length = item.getInt("length");
                if (length <= 0) throw new IllegalArgumentException("Segment lengths must be positive");
                total += length;
                ProgressStyle.Segment segment = new ProgressStyle.Segment(length);
                if (item.has("id")) segment.setId(item.getInt("id"));
                if (item.has("color")) segment.setColor(Color.parseColor(item.getString("color")));
                if (Build.VERSION.SDK_INT >= 37) Api37.setSegmentSemanticStyle(segment, item);
                segments.add(segment);
            }
            if (total != maximum) throw new IllegalArgumentException("Segment lengths must equal max progress");
            return segments;
        }

        static List<ProgressStyle.Point> points(JSONArray items, int maximum) throws JSONException {
            List<ProgressStyle.Point> points = new ArrayList<>();
            if (items == null) return points;
            for (int index = 0; index < items.length(); index++) {
                JSONObject item = items.getJSONObject(index);
                int position = item.getInt("position");
                if (position < 1 || position > maximum) throw new IllegalArgumentException("Progress point out of range");
                ProgressStyle.Point point = new ProgressStyle.Point(position);
                if (item.has("id")) point.setId(item.getInt("id"));
                if (item.has("color")) point.setColor(Color.parseColor(item.getString("color")));
                if (Build.VERSION.SDK_INT >= 37) Api37.setPointSemanticStyle(point, item);
                points.add(point);
            }
            return points;
        }

        @SuppressLint("DiscouragedApi")
        private static IconCompat localIcon(Context context, String name) {
            if (name.isEmpty()) return null;
            int id = context.getResources().getIdentifier(name, "drawable", context.getPackageName());
            if (id == 0) id = context.getResources().getIdentifier(name, "mipmap", context.getPackageName());
            return id == 0 ? null : IconCompat.createWithResource(context, id);
        }
    }

    @TargetApi(37)
    private static final class Api37 {
        static void customizeAction(PushctlAndroidNotificationActionOptions options, Action.Builder builder) {
            if (options.getSemanticAction() != null) {
                switch (options.getSemanticAction()) {
                    case PLAY -> builder.setSemanticAction(Action.SEMANTIC_ACTION_PLAY);
                    case PAUSE -> builder.setSemanticAction(Action.SEMANTIC_ACTION_PAUSE);
                    case STOP -> builder.setSemanticAction(Action.SEMANTIC_ACTION_STOP);
                    default -> { }
                }
            }
            if (options.getEmphasisHint() != null) {
                builder.setEmphasisHint(switch (options.getEmphasisHint()) {
                    case AUTO -> Action.EMPHASIS_AUTO;
                    case PRIMARY -> Action.EMPHASIS_PRIMARY;
                    case SECONDARY -> Action.EMPHASIS_SECONDARY;
                });
            }
            if (options.getStyleHint() != null) {
                builder.setStyleHint(switch (options.getStyleHint()) {
                    case AUTO -> Action.STYLE_AUTO;
                    case TEXT_ONLY -> Action.STYLE_TEXT_ONLY;
                    case ICON_AND_TEXT -> Action.STYLE_ICON_AND_TEXT;
                    case ICON_ONLY -> Action.STYLE_ICON_ONLY;
                });
            }
        }

        static MetricStyle metricStyle(JSONObject opts) throws JSONException {
            JSONArray items = opts.getJSONArray("metrics");
            if (items.length() < 1 || items.length() > 3) throw new IllegalArgumentException("MetricStyle requires 1–3 metrics");
            MetricStyle style = new MetricStyle();
            for (int index = 0; index < items.length(); index++) {
                JSONObject item = items.getJSONObject(index);
                style.addMetric(new Metric(metricValue(item), item.getString("label"), semanticStyle(item)));
            }
            if (opts.has("critical_metric")) {
                int critical = opts.getInt("critical_metric");
                if (critical < -1 || critical >= items.length()) throw new IllegalArgumentException("Invalid critical metric index");
                style.setCriticalMetric(critical);
            }
            return style;
        }

        private static Metric.MetricValue metricValue(JSONObject item) throws JSONException {
            String unit = item.optString("unit", "");
            String format = item.optString("format");
            switch (item.getString("value_type")) {
                case "integer": return new Metric.FixedInt(item.getInt("value"), unit);
                case "decimal": return fixedFloat(item, unit);
                case "text": return new Metric.FixedText(item.getString("value"), unit);
                case "date": return new Metric.FixedDate(LocalDate.parse(item.getString("value")), dateFormat(format));
                case "time": return new Metric.FixedTime(LocalTime.parse(item.getString("value")));
                case "timer": return Metric.TimeDifference.forTimer(OffsetDateTime.parse(item.getString("value")).toInstant(), timeFormat(format));
                case "stopwatch": return Metric.TimeDifference.forStopwatch(OffsetDateTime.parse(item.getString("value")).toInstant(), timeFormat(format));
                case "paused_timer": return Metric.TimeDifference.forPausedTimer(duration(item), timeFormat(format));
                case "paused_stopwatch": return Metric.TimeDifference.forPausedStopwatch(duration(item), timeFormat(format));
                default: throw new IllegalArgumentException("Unknown metric value type");
            }
        }

        private static Metric.FixedFloat fixedFloat(JSONObject item, String unit) throws JSONException {
            float value = (float) item.getDouble("value");
            if (!Float.isFinite(value)) throw new IllegalArgumentException("Decimal out of range");
            if (!item.has("min_fraction_digits") && !item.has("max_fraction_digits")) {
                return new Metric.FixedFloat(value, unit);
            }
            int minimum = item.optInt("min_fraction_digits", 0);
            int maximum = item.optInt("max_fraction_digits", Math.max(2, minimum));
            return new Metric.FixedFloat(value, unit, minimum, maximum);
        }

        private static Duration duration(JSONObject item) throws JSONException {
            long millis = item.getLong("value");
            if (millis < 0) throw new IllegalArgumentException("Paused durations must be nonnegative");
            return Duration.ofMillis(millis);
        }

        private static int dateFormat(String format) {
            switch (format) {
                case "long_date": return Metric.FixedDate.FORMAT_LONG_DATE;
                case "short_date": return Metric.FixedDate.FORMAT_SHORT_DATE;
                default: return Metric.FixedDate.FORMAT_AUTOMATIC;
            }
        }

        private static int timeFormat(String format) {
            return "chronometer".equals(format) ? Metric.TimeDifference.FORMAT_CHRONOMETER : Metric.TimeDifference.FORMAT_ADAPTIVE;
        }

        static CharSequence semanticText(JSONArray segments) {
            SpannableStringBuilder body = new SpannableStringBuilder();
            for (int index = 0; index < segments.length(); index++) {
                JSONObject part = segments.optJSONObject(index);
                if (part == null) continue;
                String text = part.optString("text");
                if (!text.isEmpty()) {
                    body.append(text, NotificationCompat.createSemanticStyleAnnotation(semanticStyle(part)), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                }
            }
            return body;
        }

        static void setSegmentSemanticStyle(ProgressStyle.Segment segment, JSONObject item) {
            if (item.has("semantic_style")) segment.setSemanticStyle(semanticStyle(item));
        }

        static void setPointSemanticStyle(ProgressStyle.Point point, JSONObject item) {
            if (item.has("semantic_style")) point.setSemanticStyle(semanticStyle(item));
        }

        private static int semanticStyle(JSONObject data) {
            switch (data.optString("semantic_style")) {
                case "info": return NotificationCompat.SEMANTIC_STYLE_INFO;
                case "safe": return NotificationCompat.SEMANTIC_STYLE_SAFE;
                case "caution": return NotificationCompat.SEMANTIC_STYLE_CAUTION;
                case "danger": return NotificationCompat.SEMANTIC_STYLE_DANGER;
                default: return NotificationCompat.SEMANTIC_STYLE_UNSPECIFIED;
            }
        }
    }
}
