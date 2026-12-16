package me.champdev.weblock;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ObjectAnimator;
import android.animation.PropertyValuesHolder;
import android.animation.StateListAnimator;
import android.app.Activity;
import android.content.Intent;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.OvershootInterpolator;
import android.widget.ProgressBar;

/**
 * Battery-friendly, hardware-accelerated animation utilities for NEXUS OS.
 * Uses GPU-composited translation/scale/alpha transforms and fast smooth interpolators (< 300ms).
 */
final class AnimUtil {
    private static final DecelerateInterpolator DECEL = new DecelerateInterpolator(1.8f);
    private static final OvershootInterpolator OVERSHOOT = new OvershootInterpolator(0.95f);

    /** Directional slide + subtle scale + fade entrance when switching main navigation tabs. */
    static void animateTabSwitch(View container, boolean forward) {
        if (container == null) return;
        container.animate().cancel();
        float shift = Home.dp(container.getContext(), forward ? 20 : -20);
        container.setAlpha(0f);
        container.setTranslationX(shift);
        container.setTranslationY(Home.dp(container.getContext(), 4));
        container.setScaleX(0.985f);
        container.setScaleY(0.985f);
        container.animate()
            .alpha(1f)
            .translationX(0f)
            .translationY(0f)
            .scaleX(1f)
            .scaleY(1f)
            .setDuration(240)
            .setInterpolator(DECEL)
            .withLayer()
            .start();
    }

    /** Subtle hardware-layer press & focus spring animation via StateListAnimator. */
    static void attachPressSpring(View v) {
        attachPressSpring(v, 0.96f, 1.03f);
    }

    static void attachPressSpring(View v, float pressedScale, float focusedScale) {
        if (v == null) return;
        float liftZ = Home.dp(v.getContext(), 4);
        StateListAnimator sla = new StateListAnimator();
        sla.addState(new int[]{android.R.attr.state_pressed},
            ObjectAnimator.ofPropertyValuesHolder(v,
                PropertyValuesHolder.ofFloat(View.SCALE_X, pressedScale),
                PropertyValuesHolder.ofFloat(View.SCALE_Y, pressedScale),
                PropertyValuesHolder.ofFloat(View.TRANSLATION_Z, 0f)).setDuration(85));
        sla.addState(new int[]{android.R.attr.state_focused},
            ObjectAnimator.ofPropertyValuesHolder(v,
                PropertyValuesHolder.ofFloat(View.SCALE_X, focusedScale),
                PropertyValuesHolder.ofFloat(View.SCALE_Y, focusedScale),
                PropertyValuesHolder.ofFloat(View.TRANSLATION_Z, liftZ)).setDuration(140));
        sla.addState(new int[0],
            ObjectAnimator.ofPropertyValuesHolder(v,
                PropertyValuesHolder.ofFloat(View.SCALE_X, 1f),
                PropertyValuesHolder.ofFloat(View.SCALE_Y, 1f),
                PropertyValuesHolder.ofFloat(View.TRANSLATION_Z, 0f)).setDuration(150));
        v.setStateListAnimator(sla);
    }

    /** Crisp staggered card/item entrance animation (scale + slide + fade) capped so long lists stay instant. */
    static void staggerIn(View v, int index) {
        if (v == null) return;
        int delay = Math.min(7, Math.max(0, index)) * 24;
        v.animate().cancel();
        v.setAlpha(0f);
        v.setTranslationY(Home.dp(v.getContext(), 12));
        v.setScaleX(0.975f);
        v.setScaleY(0.975f);
        v.animate()
            .alpha(1f)
            .translationY(0f)
            .scaleX(1f)
            .scaleY(1f)
            .setStartDelay(delay)
            .setDuration(220)
            .setInterpolator(DECEL)
            .withLayer()
            .start();
    }

    /** Fluid hero reveal with slight upward float and crisp scale settle. */
    static void animateHeroReveal(View v) {
        if (v == null) return;
        v.animate().cancel();
        v.setAlpha(0f);
        v.setTranslationY(Home.dp(v.getContext(), 8));
        v.setScaleX(0.985f);
        v.setScaleY(0.985f);
        v.animate()
            .alpha(1f)
            .translationY(0f)
            .scaleX(1f)
            .scaleY(1f)
            .setDuration(270)
            .setInterpolator(DECEL)
            .withLayer()
            .start();
    }

    /** Smoothly animates a ProgressBar instead of jarring jumps during download ticks. */
    static void animateProgressSmooth(ProgressBar bar, int target) {
        if (bar == null) return;
        int clamped = Math.max(0, Math.min(bar.getMax(), target));
        int current = bar.getProgress();
        if (current == clamped) return;
        if (!bar.isAttachedToWindow() || Math.abs(clamped - current) > bar.getMax() / 2) {
            bar.setProgress(clamped);
            return;
        }
        ObjectAnimator anim = ObjectAnimator.ofInt(bar, "progress", current, clamped);
        anim.setDuration(260);
        anim.setInterpolator(DECEL);
        anim.start();
    }

    /** Smooth pop-in scale + fade for floating HUD or custom banners. */
    static void popReveal(View v) {
        if (v == null) return;
        v.animate().cancel();
        v.setVisibility(View.VISIBLE);
        v.setAlpha(0f);
        v.setScaleX(0.94f);
        v.setScaleY(0.94f);
        v.animate()
            .alpha(1f)
            .scaleX(1f)
            .scaleY(1f)
            .setDuration(210)
            .setInterpolator(OVERSHOOT)
            .withLayer()
            .start();
    }

    /** Smooth fade out that hides view safely once completed. */
    static void fadeOutGone(View v) {
        if (v == null || v.getVisibility() == View.GONE) return;
        v.animate().cancel();
        v.animate()
            .alpha(0f)
            .setDuration(150)
            .setListener(new AnimatorListenerAdapter() {
                @Override public void onAnimationEnd(Animator animation) {
                    v.setVisibility(View.GONE);
                    v.setAlpha(1f);
                }
            })
            .start();
    }

    static void startWithTransition(Activity from, Intent intent) {
        if (from == null || intent == null) return;
        from.startActivity(intent);
        from.overridePendingTransition(R.anim.nexus_enter, R.anim.nexus_exit);
    }

    static void finishWithTransition(Activity a) {
        if (a == null) return;
        a.finish();
        a.overridePendingTransition(R.anim.nexus_pop_enter, R.anim.nexus_pop_exit);
    }
}
