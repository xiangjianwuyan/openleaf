package org.openleaf.reader;

import org.openleaf.reader.core.UiTokens;

import android.app.Activity;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

final class Ui {
    // A11Y-1: MUTED 次级文字需达 WCAG AA 4.5:1。0xFF706A65 对 PANEL(0xFFF2F1EE)=4.72:1、
    // 对面板底色(0xFFF7F3EA)=4.81:1（原 0xFF78716C 仅 4.25/4.33，低于阈值）；保持暖灰同色相。
    static final int BG=0xFFFAFAF9, INK=0xFF27272A, GREEN=0xFF44403C, MUTED=0xFF706A65;
    static final int PANEL=0xFFF2F1EE, LINE=0xFFE7E5E4;
    static int dp(Context c,float value){return Math.round(value*c.getResources().getDisplayMetrics().density);}
    static LinearLayout column(Context c){LinearLayout l=new LinearLayout(c);l.setOrientation(LinearLayout.VERTICAL);return l;}
    static LinearLayout row(Context c){LinearLayout l=new LinearLayout(c);l.setOrientation(LinearLayout.HORIZONTAL);l.setGravity(android.view.Gravity.CENTER_VERTICAL);return l;}
    static TextView text(Context c,String text,int size,int color){TextView t=new TextView(c);t.setText(text);t.setTextSize(size);t.setTextColor(color);t.setFontFeatureSettings("kern");return t;}
    static TextView title(Context c,String text,int size){TextView t=text(c,text,size,INK);t.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));return t;}
    static GradientDrawable shape(int color,int radius,Context c){GradientDrawable d=new GradientDrawable();d.setColor(color);d.setCornerRadius(dp(c,radius));return d;}
    static GradientDrawable outline(Context c,int color,int radius){GradientDrawable d=shape(color,radius,c);d.setStroke(dp(c,1),LINE);return d;}
    static Button button(Context c,String label,Runnable onClick){
        Button b=new Button(c);b.setText(label);b.setTextSize(13);b.setTextColor(INK);b.setAllCaps(false);
        b.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));b.setMinHeight(dp(c,48));b.setMinimumHeight(dp(c,48));b.setMinWidth(dp(c,48));b.setMinimumWidth(dp(c,48));
        b.setPadding(dp(c,14),dp(c,8),dp(c,14),dp(c,8));b.setStateListAnimator(null);b.setElevation(0);
        b.setBackground(new RippleDrawable(ColorStateList.valueOf(0x18000000),shape(PANEL,9,c),null));
        b.setOnClickListener(v->onClick.run());return b;
    }
    static Button button(Context c,String label,Runnable onClick,String desc){Button b=button(c,label,onClick);b.setContentDescription(desc);return b;}
    static Button primary(Context c,String label,Runnable click){Button b=button(c,label,click);b.setTextColor(Color.WHITE);b.setBackground(new RippleDrawable(ColorStateList.valueOf(0x30FFFFFF),shape(INK,9,c),null));return b;}
    static void pad(View v,int n){int p=dp(v.getContext(),n);v.setPadding(p,p,p,p);}
    static void mount(Activity a,LinearLayout root){root.setBackgroundColor(BG);root.setFitsSystemWindows(true);a.setContentView(root);SystemBars.apply(a,BG);root.setOnApplyWindowInsetsListener((v,insets)->{v.setPadding(insets.getSystemWindowInsetLeft(),insets.getSystemWindowInsetTop(),insets.getSystemWindowInsetRight(),insets.getSystemWindowInsetBottom());return insets;});root.requestApplyInsets();}
    static LinearLayout.LayoutParams weight(){return new LinearLayout.LayoutParams(0,LinearLayout.LayoutParams.WRAP_CONTENT,1);}
    static void gap(LinearLayout l,int dp){View v=new View(l.getContext());l.addView(v,new LinearLayout.LayoutParams(1,Ui.dp(l.getContext(),dp)));}

    // ---- v3 令牌重载：以下全部为追加；上面的常量与原 button/primary/mount/weight 签名一行未改 ----

    /** v3 主操作：ACCENT 实心 + ON_ACCENT 文字，命中区仍 ≥48dp（A11Y 锚点不变）。 */
    static Button primaryToken(Context c,String label,Runnable onClick,String desc){
        return tokenButton(c,label,onClick,desc,color(c, UiTokens.Role.ACCENT),
                color(c, UiTokens.Role.ON_ACCENT),UiTokens.radiusDp(UiTokens.Radius.BUTTON));
    }

    /** v3 次操作：SURFACE 底 + 1dp DIVIDER 描边 + PRIMARY 文字；描边仅辅助，不靠颜色 alone。 */
    static Button secondaryToken(Context c,String label,Runnable onClick,String desc){
        Button b=tokenButton(c,label,onClick,desc,color(c, UiTokens.Role.SURFACE),
                color(c, UiTokens.Role.PRIMARY),UiTokens.radiusDp(UiTokens.Radius.BUTTON));
        GradientDrawable bg=shape(color(c, UiTokens.Role.SURFACE),UiTokens.radiusDp(UiTokens.Radius.BUTTON),c);
        bg.setStroke(dp(c,1),color(c, UiTokens.Role.DIVIDER));
        b.setBackground(new RippleDrawable(ColorStateList.valueOf(
                color(c, UiTokens.Role.PRIMARY) & 0x18FFFFFF),bg,null));
        return b;
    }

    /** 令牌按钮公共构造：色/圆角全部来自 UiTokens，字号 14sp、命中区 48dp。 */
    static Button tokenButton(Context c,String label,Runnable onClick,String desc,int bg,int fg,int radiusDp){
        Button b=new Button(c);b.setText(label);b.setTextSize(UiTokens.textSizeSp(UiTokens.Typography.AUX));
        b.setTextColor(fg);b.setAllCaps(false);
        b.setTypeface(Typeface.create(UiTokens.fontFamily(UiTokens.Typography.BODY),Typeface.NORMAL));
        b.setMinHeight(dp(c,48));b.setMinimumHeight(dp(c,48));b.setMinWidth(dp(c,48));b.setMinimumWidth(dp(c,48));
        b.setPadding(dp(c,12),dp(c,6),dp(c,12),dp(c,6));b.setStateListAnimator(null);b.setElevation(0);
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

    /** 封面占位：左侧 6dp、右侧 12dp 圆角，取自 UiTokens.Radius。 */
    static GradientDrawable coverShape(Context c,int color){
        GradientDrawable d=new GradientDrawable();d.setColor(color);
        float left=dp(c,UiTokens.radiusDp(UiTokens.Radius.COVER_LEFT));
        float right=dp(c,UiTokens.radiusDp(UiTokens.Radius.COVER_RIGHT));
        d.setCornerRadii(new float[]{left,left,right,right,right,right,left,left});return d;
    }

    /** 令牌根容器挂载：底色来自调用方（UiTokens 取值），SystemBars 同步。 */
    static void mount(Activity a,LinearLayout root,int bgColor){
        root.setBackgroundColor(bgColor);root.setFitsSystemWindows(true);a.setContentView(root);SystemBars.apply(a,bgColor);
        root.setOnApplyWindowInsetsListener((v,insets)->{v.setPadding(insets.getSystemWindowInsetLeft(),insets.getSystemWindowInsetTop(),insets.getSystemWindowInsetRight(),insets.getSystemWindowInsetBottom());return insets;});
        root.requestApplyInsets();
    }

    // ---- v4 方向令牌注入点：以下全部为追加；上方原常量与原方法签名一行未改 ----

    /** v4 取色统一入口：从 UiPrefs.direction(c) 读偏好，委托 UiTokens.color(direction, role)。 */
    static int color(Context c,UiTokens.Role role){return UiTokens.color(UiPrefs.direction(c),role);}

    /** v4 状态底：按方向取 warn/danger 底，禁止页面硬编码浅底。 */
    static int statusBackground(Context c,UiTokens.Status s){return UiTokens.statusBackground(UiPrefs.direction(c),s);}

    /** v4 状态前景：按方向取 warn/danger 字色。 */
    static int statusForeground(Context c,UiTokens.Status s){return UiTokens.statusForeground(UiPrefs.direction(c),s);}

    /** v4 危险实心按钮前景：A/B 白、C 深。 */
    static int onStatus(Context c){return UiTokens.onStatus(UiPrefs.direction(c));}

    // ---- v4-A 视觉层：原型 A「安静书房」的排版/容器工具；全部为追加，未改上方任何签名 ----

    /** 页首衬线大标题：28sp serif，PRIMARY 墨色；行距与前后由调用方控制。 */
    static TextView hero(Context c,String text){
        TextView v=tokenText(c,text,UiTokens.Typography.HERO,UiTokens.Role.PRIMARY);
        v.setLetterSpacing(0.02f);v.setIncludeFontPadding(false);return v;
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

    /** 分组标题 18sp。 */
    static TextView sectionTitle(Context c,String text){
        return tokenText(c,text,UiTokens.Typography.GROUP_TITLE,UiTokens.Role.PRIMARY);
    }

    /** 无底色的文字动作（右上角「＋ 导入」）：ACCENT 字、48dp 命中区、无描边。 */
    static Button linkButton(Context c,String label,Runnable onClick,String desc){
        Button b=new Button(c);b.setText(label);b.setTextSize(14);b.setTextColor(color(c,UiTokens.Role.ACCENT));
        b.setAllCaps(false);b.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
        b.setBackground(new RippleDrawable(ColorStateList.valueOf(color(c,UiTokens.Role.ACCENT)&0x18FFFFFF),null,null));
        b.setStateListAnimator(null);b.setElevation(0);b.setMinHeight(dp(c,48));b.setMinimumHeight(dp(c,48));
        b.setMinWidth(dp(c,48));b.setMinimumWidth(dp(c,48));b.setPadding(dp(c,10),0,dp(c,10),0);
        b.setOnClickListener(v->onClick.run());if(desc!=null)b.setContentDescription(desc);return b;
    }

    /** 胶囊底：原型搜索框/筛选 chip 使用固定 22dp 圆角。 */
    static GradientDrawable pill(Context c,int color){return shape(color,22,c);}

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
        t.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
        t.setTextColor(selected?color(c,UiTokens.Role.ON_ACCENT):color(c,UiTokens.Role.PRIMARY));
        GradientDrawable bg=shape(selected?color(c,UiTokens.Role.ACCENT):color(c,UiTokens.Role.SURFACE),22,c);
        if(!selected)bg.setStroke(dp(c,1),color(c,UiTokens.Role.DIVIDER));
        t.setBackground(new RippleDrawable(ColorStateList.valueOf(
                color(c,UiTokens.Role.PRIMARY)&0x14FFFFFF),bg,null));
        t.setPadding(dp(c,16),dp(c,9),dp(c,16),dp(c,9));
        t.setMinimumHeight(dp(c,40));t.setGravity(android.view.Gravity.CENTER);
        t.setOnClickListener(v->onClick.run());if(desc!=null)t.setContentDescription(desc);
        return t;
    }

    /** 底部/操作栏图标项：上下排列的字形 + 11sp 标签，选中=ACCENT 胶囊底。 */
    static LinearLayout iconAction(Context c,String glyph,String label,boolean selected,Runnable onClick,String desc){
        LinearLayout col=column(c);col.setGravity(android.view.Gravity.CENTER_HORIZONTAL);
        col.setPadding(dp(c,4),dp(c,6),dp(c,4),dp(c,6));
        int fg=selected?color(c,UiTokens.Role.ACCENT):color(c,UiTokens.Role.SECONDARY);
        TextView icon=text(c,glyph,20,fg);icon.setGravity(android.view.Gravity.CENTER);
        icon.setTypeface(Typeface.create("sans-serif",Typeface.NORMAL));
        TextView caption=text(c,label,11,fg);caption.setGravity(android.view.Gravity.CENTER);
        if(selected)caption.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
        col.addView(icon);col.addView(caption);
        if(selected)col.setBackground(shape(color(c,UiTokens.Role.ACCENT_SOFT),14,c));
        col.setMinimumHeight(dp(c,56));
        col.setContentDescription(desc==null?label:desc);
        col.setOnClickListener(v->onClick.run());
        return col;
    }

    /** 分组卡片：SURFACE 底 + CARD 圆角，行内用 groupRow。 */
    static LinearLayout groupCard(Context c){
        LinearLayout card=tokenCard(c,UiTokens.Role.SURFACE,UiTokens.Radius.CARD);
        card.setPadding(dp(c,4),dp(c,4),dp(c,4),dp(c,4));return card;
    }

    /** 分组列表行：字形图标 + 标题/副标题 + 右侧 ›；last 行不画分隔线。 */
    static LinearLayout groupRow(Context c,String glyph,String title,String sub,Runnable onClick,String desc){
        LinearLayout row=row(c);
        row.setPadding(dp(c,12),dp(c,10),dp(c,8),dp(c,10));
        row.setMinimumHeight(dp(c,56));
        TextView icon=text(c,glyph,18,color(c,UiTokens.Role.ACCENT));
        icon.setGravity(android.view.Gravity.CENTER);icon.setMinWidth(dp(c,32));
        row.addView(icon);
        LinearLayout labels=column(c);labels.setPadding(dp(c,8),0,dp(c,8),0);
        TextView name=text(c,title,16,color(c,UiTokens.Role.PRIMARY));
        name.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
        labels.addView(name);
        if(sub!=null&&!sub.isEmpty())labels.addView(micro(c,sub));
        row.addView(labels,weight());
        TextView chevron=text(c,"›",20,color(c,UiTokens.Role.SECONDARY));
        chevron.setContentDescription(null);
        row.addView(chevron);
        row.setOnClickListener(v->onClick.run());
        if(desc!=null)row.setContentDescription(desc);
        return row;
    }

    /** 1dp 分隔线，与 CARD 内边距对齐。 */
    static View rule(Context c){
        View v=new View(c);v.setBackgroundColor(color(c,UiTokens.Role.DIVIDER));
        v.setLayoutParams(new LinearLayout.LayoutParams(-1,Math.max(1,dp(c,1))));return v;
    }

    /** 提示条：SOFT 底 + 12sp SECONDARY + 左侧 3dp ACCENT 竖条。 */
    static LinearLayout notice(Context c,String message){
        LinearLayout box=row(c);
        box.setBackground(shape(color(c,UiTokens.Role.SOFT),12,c));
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
