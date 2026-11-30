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

/**
 * Battery-friendly, hardware-accelerated animation utilities for NEXUS OS V1.0.
 * Uses GPU-composited translation/scale/alpha transforms without allocating heavy frame timers.
 */
final class AnimUtil {
    private static final DecelerateInterpolator DECEL = new DecelerateInterpolator(1.6f);
    private static final OvershootInterpolator OVERSHOOT = new OvershootInterpolator(1.1f);

    /** Directional slide + fade entrance when switching main navigation tabs. */
    static void animateTabSwitch(View container, boolean forward) {
        if (container == null) return;
        container.animate().cancel();
        float shift = Home.dp(container.getContext(), forward ? 24 : -24);
        container.setAlpha(0f);
        container.setTranslationX(shift);
        container.setTranslationY(Home.dp(container.getContext(), 6));
        container.animate()
            .alpha(1f)
            .translationX(0f)
            .translationY(0f)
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
        StateListAnimator sla = new StateListAnimator();
        sla.addState(new int[]{android.R.attr.state_pressed},
            ObjectAnimator.ofPropertyValuesHolder(v,
                PropertyValuesHolder.ofFloat(View.SCALE_X, pressedScale),
                PropertyValuesHolder.ofFloat(View.SCALE_Y, pressedScale)).setDuration(90));
        sla.addState(new int[]{android.R.attr.state_focused},
            ObjectAnimator.ofPropertyValuesHolder(v,
                PropertyValuesHolder.ofFloat(View.SCALE_X, focusedScale),
                PropertyValuesHolder.ofFloat(View.SCALE_Y, focusedScale)).setDuration(140));
        sla.addState(new int[0],
            ObjectAnimator.ofPropertyValuesHolder(v,
                PropertyValuesHolder.ofFloat(View.SCALE_X, 1f),
                PropertyValuesHolder.ofFloat(View.SCALE_Y, 1f)).setDuration(140));
        v.setStateListAnimator(sla);
    }

    /** Crisp staggered card/item entrance animation capped so long lists never lag. */
    static void staggerIn(View v, int index) {
        if (v == null) return;
        int delay = Math.min(8, Math.max(0, index)) * 28;
        v.setAlpha(0f);
        v.setTranslationY(Home.dp(v.getContext(), 12));
        v.animate()
            .alpha(1f)
            .translationY(0f)
            .setStartDelay(delay)
            .setDuration(220)
            .setInterpolator(DECEL)
            .withLayer()
            .start();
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
            .setDuration(200)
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
        from.startActivity(intent);
        from.overridePendingTransition(R.anim.nexus_enter, R.anim.nexus_exit);
    }

    static void finishWithTransition(Activity a) {
        a.finish();
        a.overridePendingTransition(R.anim.nexus_pop_enter, R.anim.nexus_pop_exit);
    }
}
