package org.openleaf.reader;

import org.openleaf.reader.core.UiTokens;

import android.app.Activity;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.StateListDrawable;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ImageView;
import android.widget.TextView;

final class Ui {
    // 「素笺」(digital-library-app-ui) 旧常量对齐 UiTokens A/STUDY：BG=--paper-bg、INK=--ink-primary、
    // GREEN=--accent-primary、MUTED=--ink-secondary（对 PANEL 5.95:1、对 BG 6.44:1，达 AA）、
    // PANEL=--paper-inset、LINE=--paper-border。--ink-muted #8C897E 仅作装饰，不进文字常量。
    static final int BG=0xFFF7F5F0, INK=0xFF1E201D, GREEN=0xFF24594E, MUTED=0xFF5B5951;
    static final int PANEL=0xFFEFECE5, LINE=0xFFE5E0D5;
    /** 追加的静态素笺令牌（= UiTokens A 方向），供仍用静态常量的旧页面替换硬编码色。 */
    static final int SURFACE=0xFFFFFFFF, ACCENT_SOFT=0xFFE6F0ED, LINE_STRONG=0xFFD6CFC1, DANGER=0xFF963F32;
    /** 素笺标题字体：衬线粗体（Noto Serif SC / 宋体气质）。 */
    static Typeface serifTitle(){return Typeface.create("serif",Typeface.BOLD);}
    static int dp(Context c,float value){return Math.round(value*c.getResources().getDisplayMetrics().density);}
    static LinearLayout column(Context c){LinearLayout l=new LinearLayout(c);l.setOrientation(LinearLayout.VERTICAL);return l;}
    static LinearLayout row(Context c){LinearLayout l=new LinearLayout(c);l.setOrientation(LinearLayout.HORIZONTAL);l.setGravity(android.view.Gravity.CENTER_VERTICAL);return l;}
    static TextView text(Context c,String text,int size,int color){TextView t=new TextView(c);t.setText(text);t.setTextSize(size);t.setTextColor(color);t.setFontFeatureSettings("kern");return t;}
    /** 标题：素笺规则——≥16sp 的页/分组标题走衬线粗体；更小字号多为列表行名，保留无衬线 medium 以保可读性。 */
    static TextView title(Context c,String text,int size){TextView t=text(c,text,size,color(c,UiTokens.Role.PRIMARY));
        t.setTypeface(size>=16?serifTitle():Typeface.create("sans-serif-medium",Typeface.NORMAL));return t;}
    static GradientDrawable shape(int color,int radius,Context c){GradientDrawable d=new GradientDrawable();d.setColor(color);d.setCornerRadius(dp(c,radius));return d;}
    static GradientDrawable outline(Context c,int color,int radius){GradientDrawable d=shape(color,radius,c);d.setStroke(dp(c,1),color(c,UiTokens.Role.DIVIDER));return d;}
    static Button button(Context c,String label,Runnable onClick){
        Button b=new Button(c);b.setText(label);b.setTextSize(13.5f);b.setAllCaps(false);
        b.setSingleLine(true);b.setEllipsize(android.text.TextUtils.TruncateAt.END);
        b.setTextColor(stateTextColors(color(c, UiTokens.Role.PRIMARY), color(c, UiTokens.Role.SECONDARY)));
        b.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
        b.setMinHeight(dp(c,46));b.setMinimumHeight(dp(c,46));b.setMinWidth(dp(c,48));b.setMinimumWidth(dp(c,48));
        b.setPadding(dp(c,16),dp(c,8),dp(c,16),dp(c,8));b.setStateListAnimator(null);b.setElevation(0);
        int radius = UiTokens.radiusDp(UiTokens.Radius.BUTTON);
        b.setBackground(stateButtonBg(c,
                borderedCard(c, color(c, UiTokens.Role.SURFACE), color(c, UiTokens.Role.DIVIDER), radius),
                borderedCard(c, color(c, UiTokens.Role.BACKGROUND), color(c, UiTokens.Role.DIVIDER), radius),
                color(c, UiTokens.Role.PRIMARY) & 0x18FFFFFF));
        b.setOnClickListener(v->onClick.run());return b;
    }
    static Button button(Context c,String label,Runnable onClick,String desc){Button b=button(c,label,onClick);b.setContentDescription(desc);return b;}
    static Button primary(Context c,String label,Runnable click){
        Button b=button(c,label,click);
        int radius = UiTokens.radiusDp(UiTokens.Radius.BUTTON);
        b.setTextColor(stateTextColors(color(c, UiTokens.Role.ON_ACCENT), color(c, UiTokens.Role.SECONDARY)));
        b.setBackground(stateButtonBg(c,
                shape(color(c, UiTokens.Role.ACCENT), radius, c),
                borderedCard(c, color(c, UiTokens.Role.SOFT), color(c, UiTokens.Role.DIVIDER), radius),
                0x28FFFFFF));
        return b;
    }
    static void pad(View v,int n){int p=dp(v.getContext(),n);v.setPadding(p,p,p,p);}
    static void mount(Activity a,LinearLayout root){
        int bgColor = color(a, UiTokens.Role.BACKGROUND);
        root.setBackgroundColor(bgColor);root.setFitsSystemWindows(true);a.setContentView(root);SystemBars.apply(a,bgColor);
        root.setOnApplyWindowInsetsListener((v,insets)->{v.setPadding(insets.getSystemWindowInsetLeft(),insets.getSystemWindowInsetTop(),insets.getSystemWindowInsetRight(),insets.getSystemWindowInsetBottom());return insets;});
        root.requestApplyInsets();
    }
    static LinearLayout.LayoutParams weight(){return new LinearLayout.LayoutParams(0,LinearLayout.LayoutParams.WRAP_CONTENT,1);}
    static void gap(LinearLayout l,int dp){View v=new View(l.getContext());l.addView(v,new LinearLayout.LayoutParams(1,Ui.dp(l.getContext(),dp)));}
    static void hgap(LinearLayout l,int dp){View v=new View(l.getContext());l.addView(v,new LinearLayout.LayoutParams(Ui.dp(l.getContext(),dp),1));}

    private static ColorStateList stateTextColors(int enabledColor, int disabledColor) {
        return new ColorStateList(
                new int[][]{new int[]{-android.R.attr.state_enabled}, new int[]{}},
                new int[]{disabledColor, enabledColor});
    }

    private static Drawable stateButtonBg(Context c, Drawable enabledBg, Drawable disabledBg, int rippleColor) {
        StateListDrawable states = new StateListDrawable();
        states.addState(new int[]{-android.R.attr.state_enabled}, disabledBg);
        states.addState(new int[]{}, enabledBg);
        return new RippleDrawable(ColorStateList.valueOf(rippleColor), states, null);
    }

    // ---- v3 令牌重载：以下全部为追加；上面的常量与原 button/primary/mount/weight 签名一行未改 ----

    /** v3 主操作：ACCENT 实心 + ON_ACCENT 文字，禁用自动切换柔和描边态；命中区仍 ≥48dp。 */
    static Button primaryToken(Context c,String label,Runnable onClick,String desc){
        int radius = UiTokens.radiusDp(UiTokens.Radius.BUTTON);
        Button b = tokenButton(c, label, onClick, desc, color(c, UiTokens.Role.ACCENT),
                color(c, UiTokens.Role.ON_ACCENT), radius);
        b.setTextColor(stateTextColors(color(c, UiTokens.Role.ON_ACCENT), color(c, UiTokens.Role.SECONDARY)));
        b.setBackground(stateButtonBg(c,
                shape(color(c, UiTokens.Role.ACCENT), radius, c),
                borderedCard(c, color(c, UiTokens.Role.SOFT), color(c, UiTokens.Role.DIVIDER), radius),
                0x28FFFFFF));
        return b;
    }

    /** v3 次操作：SURFACE 底 + 1dp DIVIDER 描边 + PRIMARY 文字，禁用自动柔化。 */
    static Button secondaryToken(Context c,String label,Runnable onClick,String desc){
        int radius = UiTokens.radiusDp(UiTokens.Radius.BUTTON);
        Button b = tokenButton(c, label, onClick, desc, color(c, UiTokens.Role.SURFACE),
                color(c, UiTokens.Role.PRIMARY), radius);
        b.setTextColor(stateTextColors(color(c, UiTokens.Role.PRIMARY), color(c, UiTokens.Role.SECONDARY)));
        b.setBackground(stateButtonBg(c,
                borderedCard(c, color(c, UiTokens.Role.SURFACE), color(c, UiTokens.Role.DIVIDER), radius),
                borderedCard(c, color(c, UiTokens.Role.BACKGROUND), color(c, UiTokens.Role.DIVIDER), radius),
                color(c, UiTokens.Role.PRIMARY) & 0x18FFFFFF));
        return b;
    }

    /** 令牌按钮公共构造：色/圆角全部来自 UiTokens，字号 14sp medium、命中区 48dp。 */
    static Button tokenButton(Context c,String label,Runnable onClick,String desc,int bg,int fg,int radiusDp){
        Button b=new Button(c);b.setText(label);b.setTextSize(UiTokens.textSizeSp(UiTokens.Typography.AUX));
        b.setTextColor(fg);b.setAllCaps(false);
        b.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
        b.setMinHeight(dp(c,48));b.setMinimumHeight(dp(c,48));b.setMinWidth(dp(c,48));b.setMinimumWidth(dp(c,48));
        b.setPadding(dp(c,14),dp(c,6),dp(c,14),dp(c,6));b.setStateListAnimator(null);b.setElevation(0);
        b.setBackground(new RippleDrawable(ColorStateList.valueOf(
                color(c, UiTokens.Role.PRIMARY) & 0x18FFFFFF),shape(bg,radiusDp,c),null));
        b.setOnClickListener(v->onClick.run());if(desc!=null)b.setContentDescription(desc);return b;
    }

    /** 令牌文字：字级/字体/颜色全部来自 UiTokens。 */
    static TextView tokenText(Context c,String text,UiTokens.Typography t,UiTokens.Role role){
        TextView v=new TextView(c);v.setText(text);v.setTextSize(UiTokens.textSizeSp(t));
        v.setTextColor(color(c, role));v.setTypeface(Typeface.create(UiTokens.fontFamily(t),Typeface.NORMAL));
        v.setFontFeatureSettings("kern");return v;
    }

    /** 令牌卡片容器：底色/圆角来自 UiTokens。 */
    static LinearLayout tokenCard(Context c,UiTokens.Role bg,UiTokens.Radius radius){
        LinearLayout l=column(c);l.setBackground(shape(color(c, bg),UiTokens.radiusDp(radius),c));return l;
    }

    /** 封面占位：素笺封面 rounded-[7px]，左右圆角取自 UiTokens.Radius.COVER_LEFT/RIGHT（均 7dp）。 */
    static GradientDrawable coverShape(Context c,int color){
        GradientDrawable d=new GradientDrawable();d.setColor(color);
        float left=dp(c,UiTokens.radiusDp(UiTokens.Radius.COVER_LEFT));
        float right=dp(c,UiTokens.radiusDp(UiTokens.Radius.COVER_RIGHT));
        d.setCornerRadii(new float[]{left,left,right,right,right,right,left,left});return d;
    }

    /** 令牌根容器挂载：底色来自调用方（UiTokens 取值），SystemBars 同步。 */
    static void mount(Activity a,View root,int bgColor){
        root.setBackgroundColor(bgColor);root.setFitsSystemWindows(true);a.setContentView(root);SystemBars.apply(a,bgColor);
        root.setOnApplyWindowInsetsListener((v,insets)->{v.setPadding(insets.getSystemWindowInsetLeft(),insets.getSystemWindowInsetTop(),insets.getSystemWindowInsetRight(),insets.getSystemWindowInsetBottom());return insets;});
        root.requestApplyInsets();
    }

    /** Keep reader geometry identical while bars are shown, hidden, or transiently revealed. */
    static void stableReaderInsets(Activity activity, View root) {
        stableReaderInsets(activity, root, () -> false);
    }

    static void stableReaderInsets(Activity activity, View root, java.util.function.BooleanSupplier immersiveImage) {
        if(android.os.Build.VERSION.SDK_INT>=30)activity.getWindow().setDecorFitsSystemWindows(false);
        else {
            View decor=activity.getWindow().getDecorView();
            decor.setSystemUiVisibility(decor.getSystemUiVisibility()|View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                    |View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN|View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
        }
        root.setFitsSystemWindows(false);
        root.setOnApplyWindowInsetsListener((view,insets)->{
            int left,top,right,bottom;
            if(android.os.Build.VERSION.SDK_INT>=30){
                android.graphics.Insets safe=insets.getInsetsIgnoringVisibility(
                        android.view.WindowInsets.Type.systemBars()|android.view.WindowInsets.Type.displayCutout());
                left=safe.left;top=safe.top;right=safe.right;bottom=safe.bottom;
            }else{
                left=insets.getStableInsetLeft();top=insets.getStableInsetTop();
                right=insets.getStableInsetRight();bottom=insets.getStableInsetBottom();
                if(android.os.Build.VERSION.SDK_INT>=28){
                    android.view.DisplayCutout cutout=insets.getDisplayCutout();
                    if(cutout!=null){
                        left=Math.max(left,cutout.getSafeInsetLeft());top=Math.max(top,cutout.getSafeInsetTop());
                        right=Math.max(right,cutout.getSafeInsetRight());bottom=Math.max(bottom,cutout.getSafeInsetBottom());
                    }
                }
            }
            if (immersiveImage.getAsBoolean()) {
                left = top = right = bottom = 0;
                if (android.os.Build.VERSION.SDK_INT >= 28 && insets.getDisplayCutout() != null) {
                    android.view.DisplayCutout cutout = insets.getDisplayCutout();
                    left = cutout.getSafeInsetLeft(); top = cutout.getSafeInsetTop();
                    right = cutout.getSafeInsetRight(); bottom = cutout.getSafeInsetBottom();
                }
            }
            if(view.getPaddingLeft()!=left||view.getPaddingTop()!=top
                    ||view.getPaddingRight()!=right||view.getPaddingBottom()!=bottom)
                view.setPadding(left,top,right,bottom);
            return android.os.Build.VERSION.SDK_INT>=30?android.view.WindowInsets.CONSUMED
                    :insets.consumeSystemWindowInsets();
        });
        root.requestApplyInsets();
    }

    // ---- v4 方向令牌注入点：以下全部为追加；上方原常量与原方法签名一行未改 ----

    /** 面板可在自己的上下文中提供局部配色，不改全局偏好或正文纸色。 */
    interface Palette { int color(UiTokens.Role role); }

    static int color(Context c,UiTokens.Role role){
        return c instanceof Palette palette ? palette.color(role) : UiTokens.color(UiPrefs.direction(c),role);
    }

    /** v4 状态底：按方向取 warn/danger 底，禁止页面硬编码浅底。 */
    static int statusBackground(Context c,UiTokens.Status s){return UiTokens.statusBackground(UiPrefs.direction(c),s);}

    /** v4 状态前景：按方向取 warn/danger 字色。 */
    static int statusForeground(Context c,UiTokens.Status s){return UiTokens.statusForeground(UiPrefs.direction(c),s);}

    /** v4 危险实心按钮前景：A/B 白、C 深。 */
    static int onStatus(Context c){return UiTokens.onStatus(UiPrefs.direction(c));}

    // ---- v4-A 视觉层：原型 A「安静书房」的排版/容器工具；全部为追加，未改上方任何签名 ----

    /** 页首衬线大标题：28sp serif bold（素笺 h1），PRIMARY 墨色；行距与前后由调用方控制。 */
    static TextView hero(Context c,String text){
        TextView v=tokenText(c,text,UiTokens.Typography.HERO,UiTokens.Role.PRIMARY);
        v.setTypeface(serifTitle());v.setLetterSpacing(0);if (android.os.Build.VERSION.SDK_INT >= 28) v.setAccessibilityHeading(true);return v;
    }

    /** 页首副标题：12sp SECONDARY，带 3dp 行距。 */
    static TextView subtitle(Context c,String text){
        TextView v=tokenText(c,text,UiTokens.Typography.TAB_LABEL,UiTokens.Role.SECONDARY);
        v.setLineSpacing(dp(c,3),1f);return v;
    }

    /** 元信息：11sp SECONDARY（计数、封面下方状态行）。 */
    static TextView micro(Context c,String text){
        return tokenText(c,text,UiTokens.Typography.MICRO,UiTokens.Role.SECONDARY);
    }

    /** 分组标题 18sp 衬线粗体（素笺 h2）。 */
    static TextView sectionTitle(Context c,String text){
        TextView v=tokenText(c,text,UiTokens.Typography.GROUP_TITLE,UiTokens.Role.PRIMARY);
        v.setTypeface(serifTitle());
        if (android.os.Build.VERSION.SDK_INT >= 28) v.setAccessibilityHeading(true);
        return v;
    }

    /** 无底色的文字动作（右上角「＋ 导入」）：ACCENT 字、48dp 命中区、圆角水波纹不溢出。 */
    static Button linkButton(Context c,String label,Runnable onClick,String desc){
        Button b=new Button(c);b.setText(label);b.setTextSize(14);
        b.setTextColor(stateTextColors(color(c,UiTokens.Role.ACCENT), color(c,UiTokens.Role.SECONDARY)));
        b.setAllCaps(false);b.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
        b.setBackground(new RippleDrawable(ColorStateList.valueOf(color(c,UiTokens.Role.ACCENT)&0x1CFFFFFF),
                null, shape(Color.WHITE, 10, c)));
        b.setStateListAnimator(null);b.setElevation(0);b.setMinHeight(dp(c,48));b.setMinimumHeight(dp(c,48));
        b.setMinWidth(dp(c,48));b.setMinimumWidth(dp(c,48));b.setPadding(dp(c,10),0,dp(c,10),0);
        b.setOnClickListener(v->onClick.run());if(desc!=null)b.setContentDescription(desc);return b;
    }

    /** 胶囊底：素笺 rounded-full，统一用 999dp 让 GradientDrawable 自动钳成半高圆角。 */
    static GradientDrawable pill(Context c,int color){return shape(color,999,c);}

    /** 图标按钮：22sp 字形 + 48dp 命中区，无底色（返回/清除/更多）。 */
    static Button iconButton(Context c,String glyph,Runnable onClick,String desc){
        Button b=new Button(c);b.setText(glyph);b.setTextSize(20);b.setTextColor(color(c,UiTokens.Role.PRIMARY));
        b.setAllCaps(false);
        android.graphics.drawable.ShapeDrawable halo=new android.graphics.drawable.ShapeDrawable(
                new android.graphics.drawable.shapes.OvalShape());
        halo.getPaint().setColor(Color.WHITE);
        b.setBackground(new RippleDrawable(
                ColorStateList.valueOf(color(c,UiTokens.Role.PRIMARY)&0x14FFFFFF),null,halo));
        b.setStateListAnimator(null);b.setElevation(0);b.setMinWidth(dp(c,48));b.setMinimumWidth(dp(c,48));
        b.setMinHeight(dp(c,48));b.setMinimumHeight(dp(c,48));b.setPadding(0,0,0,0);
        b.setOnClickListener(v->onClick.run());if(desc!=null)b.setContentDescription(desc);return b;
    }

    /** 下划线 tab：选中=15sp medium PRIMARY + 2dp ACCENT 下划线；未选=14sp SECONDARY。 */
    static LinearLayout tab(Context c,String label,boolean selected,Runnable onClick,String desc){
        LinearLayout col=new LinearLayout(c);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(android.view.Gravity.CENTER_HORIZONTAL);
        col.setBaselineAligned(false);
        col.setPadding(dp(c,10),dp(c,6),dp(c,10),0);
        TextView t=new TextView(c);
        t.setText(label);
        t.setTextSize(selected?15:14);
        t.setTextColor(color(c,selected?UiTokens.Role.PRIMARY:UiTokens.Role.SECONDARY));
        t.setTypeface(Typeface.create(selected?"sans-serif-medium":"sans-serif",Typeface.NORMAL));
        t.setSingleLine(true);
        t.setIncludeFontPadding(false);
        t.setGravity(android.view.Gravity.CENTER);
        col.addView(t,new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        View underline=new View(c);
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(dp(c,selected?22:1),dp(c,2));
        lp.topMargin=dp(c,6);
        underline.setLayoutParams(lp);
        underline.setBackgroundColor(selected?color(c,UiTokens.Role.ACCENT):Color.TRANSPARENT);
        col.addView(underline,lp);
        col.setOnClickListener(v->onClick.run());
        col.setClickable(true);
        col.setFocusable(true);
        col.setMinimumHeight(dp(c,48));
        if(desc!=null)col.setContentDescription(desc);
        return col;
    }

    /** 筛选 chip：选中=ACCENT 实心 + ON_ACCENT 字；未选=SURFACE + 1dp DIVIDER 描边。 */
    static TextView chip(Context c,String label,boolean selected,Runnable onClick,String desc){
        TextView t=new TextView(c);t.setText(label);t.setTextSize(13);
        t.setSingleLine(true);t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        t.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
        t.setTextColor(selected?color(c,UiTokens.Role.ON_ACCENT):color(c,UiTokens.Role.PRIMARY));
        GradientDrawable bg=shape(selected?color(c,UiTokens.Role.ACCENT):color(c,UiTokens.Role.SURFACE),999,c);
        if(!selected)bg.setStroke(dp(c,1),color(c,UiTokens.Role.DIVIDER));
        t.setBackground(new RippleDrawable(ColorStateList.valueOf(
                color(c,UiTokens.Role.PRIMARY)&0x14FFFFFF),bg,null));
        t.setPadding(dp(c,16),dp(c,8),dp(c,16),dp(c,8));
        t.setMinimumHeight(dp(c,38));t.setGravity(android.view.Gravity.CENTER);
        t.setOnClickListener(v->onClick.run());if(desc!=null)t.setContentDescription(desc);
        return t;
    }

    /** 底部/操作栏图标项：上下排列的字形 + 11sp 标签，选中=ACCENT_SOFT 胶囊底，带圆角水波纹。 */
    static LinearLayout iconAction(Context c,String glyph,String label,boolean selected,Runnable onClick,String desc){
        LinearLayout col=column(c);col.setGravity(android.view.Gravity.CENTER_HORIZONTAL);
        col.setPadding(dp(c,4),dp(c,6),dp(c,4),dp(c,6));
        int fg=selected?color(c,UiTokens.Role.ACCENT):color(c,UiTokens.Role.SECONDARY);
        TextView icon=text(c,glyph,20,fg);icon.setGravity(android.view.Gravity.CENTER);
        icon.setTypeface(Typeface.create("sans-serif",Typeface.NORMAL));
        TextView caption=text(c,label,11,fg);caption.setGravity(android.view.Gravity.CENTER);
        if(selected)caption.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
        col.addView(icon);col.addView(caption);
        Drawable content = selected ? shape(color(c,UiTokens.Role.ACCENT_SOFT),UiTokens.radiusDp(UiTokens.Radius.TAB_SELECTED),c) : null;
        col.setBackground(new RippleDrawable(ColorStateList.valueOf(color(c,UiTokens.Role.ACCENT)&0x20FFFFFF),
                content, shape(Color.WHITE, UiTokens.radiusDp(UiTokens.Radius.TAB_SELECTED), c)));
        col.setMinimumHeight(dp(c,56));
        col.setContentDescription(desc==null?label:desc);
        col.setOnClickListener(v->onClick.run());
        return col;
    }

    /** 分组卡片：SURFACE 底 + 1dp DIVIDER 细描边 + CARD 圆角，行内用 groupRow。 */
    static LinearLayout groupCard(Context c){
        LinearLayout card=column(c);
        card.setBackground(borderedCard(c, color(c, UiTokens.Role.SURFACE),
                color(c, UiTokens.Role.DIVIDER), UiTokens.radiusDp(UiTokens.Radius.CARD)));
        card.setPadding(dp(c,6),dp(c,6),dp(c,6),dp(c,6));return card;
    }

    /** 分组列表行：36dp 圆角字形徽章 + 标题/副标题 + 右侧 ›。 */
    static LinearLayout groupRow(Context c,String glyph,String title,String sub,Runnable onClick,String desc){
        LinearLayout row=row(c);
        row.setPadding(dp(c,10),dp(c,10),dp(c,12),dp(c,10));
        row.setMinimumHeight(dp(c,58));
        TextView icon=text(c,glyph,17,color(c,UiTokens.Role.ACCENT));
        icon.setGravity(android.view.Gravity.CENTER);
        icon.setBackground(shape(color(c,UiTokens.Role.ACCENT_SOFT),8,c));
        icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        row.addView(icon,new LinearLayout.LayoutParams(dp(c,36),dp(c,36)));
        LinearLayout labels=column(c);labels.setPadding(dp(c,12),0,dp(c,8),0);
        TextView name=text(c,title,16,color(c,UiTokens.Role.PRIMARY));
        name.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
        labels.addView(name);
        if(sub!=null&&!sub.isEmpty())labels.addView(subtitle(c,sub));
        row.addView(labels,weight());
        TextView chevron=text(c,"›",20,color(c,UiTokens.Role.SECONDARY));
        chevron.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        row.addView(chevron);
        GradientDrawable mask=shape(Color.WHITE,10,c);
        row.setBackground(new RippleDrawable(ColorStateList.valueOf(color(c,UiTokens.Role.ACCENT)&0x20FFFFFF),null,mask));
        row.setFocusable(true);
        row.setOnClickListener(v->onClick.run());
        if(desc!=null)row.setContentDescription(desc);
        return row;
    }

    /** 播放器和阅读器共用的矢量分组行，避免功能菜单回退到系统 Unicode 字形。 */
    static LinearLayout groupRow(Context c, ReadestIcons.Kind kind, String title, String sub,
                                 Runnable onClick, String desc) {
        LinearLayout row = row(c);
        row.setPadding(dp(c, 10), dp(c, 10), dp(c, 12), dp(c, 10));
        row.setMinimumHeight(dp(c, 58));
        ImageView icon = ReadestIcons.iconView(c, kind, 20, color(c, UiTokens.Role.ACCENT));
        icon.setScaleType(ImageView.ScaleType.CENTER);
        icon.setBackground(shape(color(c, UiTokens.Role.ACCENT_SOFT), 8, c));
        icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        row.addView(icon, new LinearLayout.LayoutParams(dp(c, 36), dp(c, 36)));
        LinearLayout labels = column(c);
        labels.setPadding(dp(c, 12), 0, dp(c, 8), 0);
        TextView name = text(c, title, 16, color(c, UiTokens.Role.PRIMARY));
        name.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        labels.addView(name);
        if (sub != null && !sub.isEmpty()) labels.addView(subtitle(c, sub));
        row.addView(labels, weight());
        TextView chevron = text(c, "›", 20, color(c, UiTokens.Role.SECONDARY));
        chevron.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        row.addView(chevron);
        GradientDrawable mask = shape(Color.WHITE, 10, c);
        row.setBackground(new RippleDrawable(ColorStateList.valueOf(color(c, UiTokens.Role.ACCENT) & 0x20FFFFFF),
                null, mask));
        row.setFocusable(true);
        row.setOnClickListener(v -> onClick.run());
        if (desc != null) row.setContentDescription(desc);
        return row;
    }

    /** 1dp 分隔线，与 CARD 内边距对齐。 */
    static View rule(Context c){
        View v=new View(c);v.setBackgroundColor(color(c,UiTokens.Role.DIVIDER));
        v.setLayoutParams(new LinearLayout.LayoutParams(-1,Math.max(1,dp(c,1))));return v;
    }

    /** 提示条：SOFT 底 + 1dp DIVIDER 描边 + 12sp SECONDARY + 左侧 3dp ACCENT 竖条。 */
    static LinearLayout notice(Context c,String message){
        LinearLayout box=row(c);
        box.setBackground(borderedCard(c, color(c,UiTokens.Role.SOFT), color(c,UiTokens.Role.DIVIDER), 12));
        box.setPadding(dp(c,12),dp(c,10),dp(c,12),dp(c,10));
        View bar=new View(c);bar.setBackgroundColor(color(c,UiTokens.Role.ACCENT));
        box.addView(bar,new LinearLayout.LayoutParams(dp(c,3),-1));
        TextView t=text(c,message,12,color(c,UiTokens.Role.SECONDARY));
        t.setLineSpacing(dp(c,2),1f);
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,-2,1);lp.leftMargin=dp(c,10);
        box.addView(t,lp);return box;
    }

    /** 封面浅色底：按 key 稳定取 A 方向低饱和色，白字/深墨字都保持可读。 */
    static int coverTint(Context c,String key){
        final int[] tints={0xFFDEE8D6,0xFFEFDCD6,0xFFDCE4EA,0xFFECE3CF,0xFFE3E1EC,0xFFDCE7E4};
        int hash=key==null?0:key.hashCode();
        return tints[Math.abs(hash)%tints.length];
    }

    /** 书封织布色板（深低饱和经典书封，搭配象牙白字在明/暗主题下均 ≥ 4.95:1 对比度）。 */
    static final int BOOKCLOTH_INK = 0xFFF7F5EF;
    static final int BOOKCLOTH_INK_SUB = 0xCCF7F5EF;
    static int bookclothColor(String key){
        final int[] shades={0xFF3B6255,0xFF735769,0xFF4B5A75,0xFF8B5B45,0xFF7D6744,0xFF3C6169};
        int hash=key==null?0:key.hashCode();
        return shades[Math.floorMod(hash,shades.length)];
    }

    /** 带 1dp 细描边的圆角卡片底，用于文件夹卡、书封、胶囊与弹窗卡片。 */
    /** 按 SectionSpec 渲染二级分区（《新定位技术架构演进方案》§5.2）：无贡献项时只渲染真实边界说明，不生成假按钮。 */
    static LinearLayout section(Context c, org.openleaf.reader.core.SectionSpec spec) {
        LinearLayout box = column(c);
        if (spec == null) return box;
        if (!spec.title.isEmpty()) {
            box.addView(sectionTitle(c, spec.title));
            gap(box, 8);
        }
        if (!spec.boundaryText.isEmpty()) {
            box.addView(notice(c, spec.boundaryText));
        } else if (spec.rows.isEmpty() && !spec.emptyText.isEmpty()) {
            box.addView(notice(c, spec.emptyText));
        }
        return box;
    }

    static GradientDrawable borderedCard(Context c,int bgColor,int strokeColor,int radiusDp){
        GradientDrawable d=shape(bgColor,radiusDp,c);
        d.setStroke(Math.max(1,dp(c,1)),strokeColor);
        return d;
    }

    /** 竖排衬线书名：仅 CJK 逐字换行；连字符外语书名回退横向衬线两行，避免逐字断词。 */
    static TextView verticalTitle(Context c,String title,int sizeSp,int color,int maxLines){
        String clean=title==null?"":title.trim();
        boolean hasCjk=false,hasLatin=false;
        for(int i=0;i<clean.length();i++){
            char ch=clean.charAt(i);
            if(Character.isWhitespace(ch))continue;
            Character.UnicodeScript sc=Character.UnicodeScript.of(ch);
            if(sc==Character.UnicodeScript.HAN||sc==Character.UnicodeScript.HIRAGANA
                    ||sc==Character.UnicodeScript.KATAKANA||sc==Character.UnicodeScript.HANGUL)hasCjk=true;
            else if(Character.isLetterOrDigit(ch)||ch=='\'')hasLatin=true;
        }
        // 纯 CJK 才竖排；含拉丁/数字的混排标题回退横排，避免 “Beta 合成” 被拆成 B/e/t/a/合/成。
        boolean cjk=hasCjk&&!hasLatin;
        TextView t=new TextView(c);
        if(cjk){
            StringBuilder sb=new StringBuilder();
            for(int i=0;i<clean.length();i++){
                char ch=clean.charAt(i);
                if(Character.isWhitespace(ch))continue;
                if(sb.length()>0)sb.append("\n");
                sb.append(ch);
            }
            t.setText(sb.toString());
            int chars=sb.length()==0?0:clean.replace(" ","").length();
            int size=chars>=8?Math.max(11,sizeSp-4):chars>=5?Math.max(12,sizeSp-2):sizeSp;
            t.setTextSize(size);
            t.setLineSpacing(0f,1f);
            t.setMaxLines(Math.max(maxLines,Math.min(9,chars)));
            t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        }else{
            t.setText(clean);
            t.setTextSize(sizeSp);
            t.setLineSpacing(dp(c,2),1f);
            t.setMaxLines(2);
            t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        }
        t.setTextColor(color);
        t.setTypeface(Typeface.create("serif",Typeface.NORMAL));
        t.setIncludeFontPadding(false);t.setGravity(android.view.Gravity.CENTER);
        return t;
    }
}
