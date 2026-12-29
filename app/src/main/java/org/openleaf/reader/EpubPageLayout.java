package org.openleaf.reader;

/**
 * 文件名：EpubPageLayout.java
 * 所属模块：Android / EPUB 阅读器
 * 文件职责：生成受信任的阅读页布局 CSS 与页内脚本，统一处理横排、基础竖排和分页锚点。
 */
final class EpubPageLayout {
    private EpubPageLayout() { }

    static String css(boolean paged) { return css(paged, 20); }

    static String css(boolean paged, int sideMargin) { return css(paged, sideMargin, false); }

    static String css(boolean paged, int sideMargin, boolean originalLayout) {
        return css(paged, sideMargin, originalLayout, false);
    }

    /**
     * 生成当前 EPUB 阅读模式的基础页面几何；竖排仍使用横向滚动轴完成右到左分页。
     * @param vertical 是否使用 vertical-rl；调用方保证竖排启用时分页模式也已启用
     */
    static String css(boolean paged, int sideMargin, boolean originalLayout, boolean vertical) {
        // Shared intent uses the text reader's 12-64dp tiers; the old 8-32 clamp silently ate 40/48/64.
        int margin = Math.max(12, Math.min(64, sideMargin));
        int gap = 2 * margin;
        String shared = "html{width:100%;}body{overflow-wrap:anywhere;}"
                + "#epub-content{min-width:0;}img{object-fit:contain;}"
                + "#epub-content img[data-epub-page-image]{display:block!important;box-sizing:border-box!important;width:100%!important;height:auto!important;max-width:100%!important;max-height:100vh!important;object-fit:contain!important;margin:0 auto!important;break-inside:avoid;}"
                + "#epub-content p,#epub-content li{orphans:2;widows:2;}";
        if (!paged) return shared
                + (originalLayout
                    ? "html{overflow-x:hidden;overflow-y:auto;}body{box-sizing:border-box;margin:0;padding:20px " + margin + "px 40px;}"
                    : "html{overflow-x:hidden;overflow-y:auto;}body{box-sizing:border-box;max-width:42em;margin:0 auto;padding:20px " + margin + "px 40px;}")
                + "#epub-content{padding-bottom:1em;}";
        if (vertical) {
            // 竖排的每一页仍占一个屏宽；column-width 对应纵向文字的行高（物理屏高）。
            return shared
                    + "html{height:100%;writing-mode:vertical-rl!important;overflow-x:auto;overflow-y:hidden;touch-action:none;}"
                    + "body{box-sizing:border-box;width:100%;height:100%;margin:0;padding:16px " + margin + "px;max-width:none;writing-mode:vertical-rl!important;}"
                    + "#epub-content{box-sizing:border-box;width:100%;height:100%;column-width:calc(100vh - 32px);"
                    + "column-gap:" + gap + "px;column-fill:auto;writing-mode:vertical-rl!important;text-orientation:mixed!important;}"
                    + "#epub-content .epub-body{background-attachment:fixed!important;}"
                    + (originalLayout ? "#epub-content img{max-width:100%;}"
                        : "#epub-content img{max-height:calc(100vh - 8em);width:auto;}")
                    + "#epub-content figure{break-inside:avoid;max-width:100%;}"
                    + "#epub-content table{overflow:visible;}#epub-content pre{white-space:pre-wrap;}";
        }
        return shared
                // overflow:hidden would make the document non-scrollable here, so scrollTo() clamps
                // to 0 and pages can only be reached by dragging. Keep horizontal scrolling real.
                + "html{height:100%;overflow-x:auto;overflow-y:hidden;touch-action:none;}body{box-sizing:border-box;width:100%;height:100%;margin:0;padding:16px " + margin + "px;max-width:none;}"
                + "#epub-content{height:100%;column-width:calc(100vw - " + gap + "px);column-gap:" + gap + "px;column-fill:auto;}"
                + "#epub-content .epub-body{background-attachment:fixed!important;}"
                + (originalLayout ? "#epub-content img{max-width:100%;}"
                    : "#epub-content img{max-height:calc(100vh - 8em);width:auto;}")
                + "#epub-content figure{break-inside:avoid;max-width:100%;}"
                + "#epub-content table{overflow:visible;}"
                + "#epub-content pre{white-space:pre-wrap;}";
    }

    private static final java.util.regex.Pattern CARD_ART = java.util.regex.Pattern.compile(
            "(?:^|;)\\s*background\\s*:[^;,]*url\\(\"image/[0-9]{1,8}\"\\)\\s+no-repeat(?:\\s+[^;,]*)?\\s*;");

    /** A narrow decorative volume-title profile, not a heuristic for arbitrary image-with-text pages. */
    static boolean isVolumeTitle(org.jsoup.nodes.Document document) {
        // Volume covers come in two profiles: the classic .sec1 + .sectite card art, and
        // the 多看 "fenjuan" body with a .head heading. Select either before checking shape.
        org.jsoup.nodes.Element body = document.selectFirst("body > .epub-body.sec1, body > .epub-body.fenjuan");
        if (body == null || body.childrenSize() != 1 || !body.ownText().isBlank()) return false;
        // fenjuan covers put .head directly under .epub-body; classic sec1 covers wrap it in a div.
        boolean fenjuan = org.openleaf.reader.core.EpubVideoLayout.isVolumeTitleClass(body.className());
        org.jsoup.nodes.Element art = body.child(0);
        org.jsoup.nodes.Element heading = fenjuan ? art
                : (art.normalName().equals("div") && art.childrenSize() == 1 && art.ownText().isBlank()
                    ? art.child(0) : null);
        if (heading == null) return false;
        String title = heading.text();
        if (!fenjuan && heading.normalName().matches("h[1-6]") && heading.hasClass("sectitle")
                && heading.childrenSize() == 0 && !title.isBlank() && title.length() <= 48
                && document.body().text().equals(title) && CARD_ART.matcher(art.attr("style")).find()) return true;
        // "fenjuan" volume covers: body.fenjuan + h2.head with a background url on the body style.
        // The 多看 background rule is usually emitted in a separate <style> block rather than
        // an inline style attribute; accept either as long as a fenjuan background rule exists.
        boolean hasFenjuanBackground = body.attr("style").contains("background")
                || (document.head() != null && document.head().html().contains(".fenjuan")
                    && document.head().html().contains("background"))
                || document.body().html().contains(".fenjuan")
                    && document.body().html().contains("background");
        if (fenjuan && org.openleaf.reader.core.EpubVideoLayout.needsVolumeOverride(body.className(), heading.className())
                && heading.normalName().matches("h[1-6]") && heading.childrenSize() == 0
                && !title.isBlank() && title.length() <= 48 && document.body().text().equals(title)
                && hasFenjuanBackground) return true;
        return false;
    }

    private static String immersivePageCss(boolean einkMode) {
        return "html,body{width:100%;height:100%;margin:0;padding:0;max-width:none;overflow:hidden;touch-action:none;background:"
                + (einkMode ? "#fff" : "#111") + ";}"
                + "#epub-content{position:static;width:100%;height:100%;overflow:hidden;}";
    }

    static String volumeTitleCss() {
        String body = "#epub-content > .epub-body.sec1";
        String art = body + " > div";
        return immersivePageCss(false)
                + body + "{box-sizing:border-box!important;width:100%!important;height:100%!important;"
                + "margin:0!important;padding:0!important;max-width:none!important;background-attachment:scroll!important;}"
                + art + "{box-sizing:border-box!important;width:100%!important;height:100%!important;margin:0!important;"
                + "padding:clamp(8px,9vh,84px) 4vw clamp(8px,10vh,90px)!important;display:grid!important;"
                + "grid-template-rows:minmax(0,1fr) auto;row-gap:clamp(6px,4vh,40px);background-size:0 0!important;}"
                + art + "::before{content:'';display:block;min-height:0;background-image:inherit;"
                + "background-repeat:no-repeat;background-position:center;background-size:contain;}"
                + art + " > .sectitle{margin:0!important;padding:0!important;text-align:center!important;"
                + "font-size:clamp(16px, min(170%, 9vh), 56px)!important;line-height:1.2!important;}"
                // 多看 fenjuan volume covers put .head directly under the body; give the body
                // the same full-page geometry so the contained background art is not cropped.
                + "#epub-content > .epub-body.fenjuan{box-sizing:border-box!important;width:100%!important;"
                + "height:100%!important;margin:0!important;padding:0!important;max-width:none!important;"
                + "background-attachment:scroll!important;}"
                // Shared policy: full-bleed background art, natural heading width, no oversized offset.
                + org.openleaf.reader.core.EpubVideoLayout.volumeTitleCss();
    }

    static String imagePageCss(boolean einkMode) {
        return immersivePageCss(einkMode)
                + "#epub-content *{position:static!important;}"
                + "#epub-content img[data-epub-preview]{position:absolute!important;inset:0!important;display:block!important;"
                + "width:100%!important;height:100%!important;max-width:none!important;max-height:none!important;"
                + "margin:0!important;padding:0!important;border:0!important;object-fit:contain!important;object-position:center!important;background:transparent!important;}"
                // Shared image-fit policy applies to every still image on an image page.
                + org.openleaf.reader.core.EpubVideoLayout.imageFitCss();
    }

    static String bootstrap(boolean paged) {
        return bootstrap(paged, false);
    }

    static String bootstrap(boolean paged, boolean imagePage) {
        return bootstrap(paged, imagePage, 0);
    }

    /** pageGeneration 注入到页面，applyAnnotations 执行前自检，防止旧章标注画到新页。 */
    static String bootstrap(boolean paged, boolean imagePage, int pageGeneration) {
        return bootstrap(paged, imagePage, pageGeneration, false);
    }

    /** 将页方向与代次一并注入，避免竖排恢复沿用横排的 scrollX 正方向。 */
    static String bootstrap(boolean paged, boolean imagePage, int pageGeneration, boolean vertical) {
        return "(function(){var paged=" + paged + ",imagePage=" + imagePage + ",vertical=" + vertical
                + ",pageGeneration=" + pageGeneration + ";" + SCRIPT + "})()";
    }

    private static final String SCRIPT = """
        var content=document.getElementById('epub-content');
        if(!content)return [0,1];
        function viewW(){return Math.max(1,document.documentElement.clientWidth||document.body.clientWidth||1);}
        function viewH(){return Math.max(1,document.documentElement.clientHeight||document.body.clientHeight||1);}
        function width(){return viewW();}
        function count(){return paged&&!imagePage?Math.max(1,Math.round(document.scrollingElement.scrollWidth/width())):1;}
        function index(){return paged?Math.max(0,Math.min(count()-1,Math.round((vertical?-window.scrollX:window.scrollX)/width()))):0;}
        function go(n){n=Math.max(0,Math.min(count()-1,n));var x=paged?(vertical?-n*width():n*width()):0;window.scrollTo(x,0);
          if(paged&&Math.abs(window.scrollX-x)>1){content.scrollWidth;window.scrollTo(x,0);}fitBottomIllustration();return [index(),count()];}
        function turn(delta){var target=index()+delta;return target<0||target>=count()?false:go(target);}
        var bottomIllustration;
        function fitBottomIllustration(){
          if(!bottomIllustration||!bottomIllustration.image.naturalWidth||!bottomIllustration.image.naturalHeight)return;
          var art=bottomIllustration, rects=art.element.getClientRects(), clip=null, largest=0;
          for(var i=0;i<rects.length;i++){
            var rect=rects[i],left=Math.max(0,rect.left),right=Math.min(viewW(),rect.right);
            var top=Math.max(0,rect.top),bottom=Math.min(viewH(),rect.bottom);
            if(right<=left||bottom<=top)continue;
            var area=(right-left)*(bottom-top);
            if(area>largest){largest=area;clip={left:left,right:right,top:top,bottom:bottom};}
          }
          if(!clip)return;
          var ratio=art.image.naturalWidth/art.image.naturalHeight;
          var imageWidth=Math.min(viewW()*art.fraction,clip.right-clip.left,(clip.bottom-clip.top)*ratio);
          art.element.style.setProperty('background-size',imageWidth+'px auto','important');
          art.element.style.setProperty('background-position',clip.left+'px '+(clip.bottom-imageWidth/ratio)+'px','important');
        }
        function initBottomIllustration(){
          if(!paged)return;
          var element=content.querySelector('.epub-body');
          if(!element)return;
          var style=getComputedStyle(element),raw=style.backgroundImage;
          // Chromium can omit an implicit auto height when serializing background-size.
          var size=style.backgroundSize.split(' ');
          if(style.backgroundRepeat!=='no-repeat'||style.backgroundPosition!=='0% 100%'
              ||style.backgroundAttachment!=='fixed'||!size[0].endsWith('%')
              ||size.length>2||(size.length===2&&size[1]!=='auto'))return;
          var fraction=Number(size[0].slice(0,-1))/100;
          if(!(fraction>0&&fraction<=1))return;
          var prefix='url("https://epub.openleaf.invalid/image/';
          if(!raw.startsWith(prefix)||!raw.endsWith('")')||!/^[0-9]{1,8}$/.test(raw.slice(prefix.length,-2)))return;
          var image=new Image();
          bottomIllustration={element:element,image:image,fraction:fraction};
          image.onload=fitBottomIllustration;
          image.src=raw.slice(5,-2);
          fitBottomIllustration();
        }
        var fittedBorders=[];
        function fitDecorativeBorders(){
          var sides=['top','right','bottom','left'];
          // Restore author units and priorities before measuring a new viewport or font size.
          for(var i=0;i<fittedBorders.length;i++){
            var saved=fittedBorders[i];
            for(var j=0;j<sides.length;j++){
              var property='border-'+sides[j]+'-width',original=saved.values[j];
              if(original[0])saved.element.style.setProperty(property,original[0],original[1]);
              else saved.element.style.removeProperty(property);
            }
          }
          fittedBorders=[];
          var layout=getComputedStyle(content);
          var available=content.clientWidth||viewW();
          var column=parseFloat(layout.columnWidth);
          if(paged&&!vertical&&column>0)available=Math.min(available,column);
          available-=(parseFloat(layout.paddingLeft)||0)+(parseFloat(layout.paddingRight)||0);
          if(!(available>0))return;
          var elements=content.querySelectorAll('*');
          for(var i=0;i<elements.length;i++){
            var element=elements[i],style=getComputedStyle(element);
            if(!style.borderImageSource||style.borderImageSource==='none')continue;
            var widths=[],values=[];
            for(var j=0;j<sides.length;j++){
              var property='border-'+sides[j]+'-width';
              widths.push(parseFloat(style.getPropertyValue(property))||0);
              values.push([element.style.getPropertyValue(property),element.style.getPropertyPriority(property)]);
            }
            // Large image frames must leave at least 80% of one reading column for content.
            var horizontal=widths[1]+widths[3],limit=available*.2;
            if(horizontal<=limit||horizontal<=0)continue;
            var scale=limit/horizontal;
            for(var j=0;j<sides.length;j++)element.style.setProperty('border-'+sides[j]+'-width',(widths[j]*scale)+'px','important');
            fittedBorders.push({element:element,values:values});
          }
        }
        var scrollExtent;
        function fitScrollExtent(){
          // Measure without the old spacer so reflow can also reduce the page count.
          if(scrollExtent)scrollExtent.style.display='none';
          var requiredWidth=count()*width();
          if(document.scrollingElement.scrollWidth>=requiredWidth)return;
          // Reserve the final gutter outside the chapter to preserve its CFI paths.
          if(!scrollExtent){
            scrollExtent=document.createElement('div');
            scrollExtent.setAttribute('aria-hidden','true');
            scrollExtent.style.cssText='position:absolute;top:0;height:1px;visibility:hidden;pointer-events:none';
            scrollExtent.style.left=vertical?'auto':'0';
            scrollExtent.style.right=vertical?'0':'auto';
            document.body.appendChild(scrollExtent);
          }
          scrollExtent.style.width=requiredWidth+'px';
          scrollExtent.style.display='block';
        }
        function fitPageImages(){
          var images=content.querySelectorAll('img[data-epub-page-image]');
          if(!images.length)return;
          var bodyStyle=getComputedStyle(document.body),layout=getComputedStyle(content);
          var available=paged?content.clientHeight:viewH()-(parseFloat(bodyStyle.paddingTop)||0)-(parseFloat(bodyStyle.paddingBottom)||0);
          available-=(parseFloat(layout.paddingTop)||0)+(parseFloat(layout.paddingBottom)||0);
          for(var i=0;i<images.length;i++){
            var image=images[i],height=available;
            for(var parent=image.parentElement;parent&&parent!==content;parent=parent.parentElement){
              var style=getComputedStyle(parent);
              height-=(parseFloat(style.marginTop)||0)+(parseFloat(style.marginBottom)||0)
                +(parseFloat(style.paddingTop)||0)+(parseFloat(style.paddingBottom)||0)
                +(parseFloat(style.borderTopWidth)||0)+(parseFloat(style.borderBottomWidth)||0);
            }
            height=Math.max(1,height);
            image.style.setProperty('height',height+'px','important');
            image.style.setProperty('max-height',height+'px','important');
          }
        }
        function fitColumns(){
          if(imagePage)return;
          if(paged){
            var lh=parseFloat(getComputedStyle(content).lineHeight)||32;
            // viewH() is the layout viewport; innerHeight can include a scaled visual viewport.
            content.style.height=Math.max(lh,Math.floor((viewH()-32)/lh)*lh)+'px';
          }
          fitDecorativeBorders();
          fitPageImages();
          if(paged)fitScrollExtent();
        }
        fitColumns();
        initBottomIllustration();
        function visible(r){return r.width>0&&r.height>0&&r.right>20&&r.left<width()-20&&r.bottom>16&&r.top<viewH()-16;}
        function textRect(node,off){
          var range=document.createRange();
          range.setStart(node,off);range.setEnd(node,off+1);
          return range.getBoundingClientRect();
        }
        function visibleTextOffset(element){
          var walker=document.createTreeWalker(element,NodeFilter.SHOW_TEXT),node,base=0;
          while(node=walker.nextNode()){
            if(node.length){
              var lo=0,hi=node.length;
              while(lo<hi){
                var mid=Math.floor((lo+hi)/2),r=textRect(node,mid);
                var before=vertical&&paged?r.left>=width()-20:(paged?r.right<=20:r.bottom<=16);
                if(before)lo=mid+1;else hi=mid;
              }
              if(lo<node.length&&visible(textRect(node,lo)))return base+lo;
            }
            base+=node.length;
          }
          return null;
        }
        // 比较的是当前排版行，不是整个可见区域。同一段下一行仍是新的跳转目标。
        // 只有同章的显式文字跳转传入目标；保存进度和历史回放不增加测量开销。
        function capture(path,offset){
          var anchor=capturePosition();
          if(!anchor||!path||paged)return anchor;
          var first=locate(anchor.path,anchor.offset,1)[0],target=locate(path,offset,1)[0];
          if(first&&target){
            var a=first.getBoundingClientRect(),b=target.getBoundingClientRect();
            anchor.sameLine=visible(b)&&Math.abs(a.top-b.top)<1;
          }
          return anchor;
        }
        function capturePosition(){
          var node=null,off=0;
          if(document.caretRangeFromPoint){
            var range=document.caretRangeFromPoint(vertical?viewW()-22:22,18+(parseFloat(getComputedStyle(content).lineHeight)||32)/2);
            if(range&&content.contains(range.startContainer)){node=range.startContainer;off=range.startOffset;}
          }
          var element=node?(node.nodeType===1?node:node.parentElement):null;
          while(element&&element!==content&&!element.hasAttribute('data-cfi'))element=element.parentElement;
          // A caret that resolves to an off-screen wrapper (multi-column paint offset) must not win.
          if(element&&element!==content&&node.nodeType===3&&off<node.length&&visible(textRect(node,off))){
            var before=document.createRange();before.selectNodeContents(element);
            try{before.setEnd(node,off);return {path:element.getAttribute('data-cfi'),offset:before.toString().length};}catch(ignored){}
          }
          var all=content.querySelectorAll('[data-cfi]'),best=null,bestY=1e9,bestX=1e9,bestDepth=-1;
          for(var i=0;i<all.length;i++){
            var depth=0,up=all[i].parentElement;
            while(up&&up!==content){depth++;up=up.parentElement;}
            var rects=all[i].getClientRects();
            for(var j=0;j<rects.length;j++){
              var r=rects[j];
              var earlierX=vertical?r.left>bestX:r.left<bestX;
              if(visible(r)&&(r.top<bestY-1||(Math.abs(r.top-bestY)<1&&(depth>bestDepth||(depth===bestDepth&&earlierX))))){best=all[i];bestY=r.top;bestX=r.left;bestDepth=depth;}
            }
          }
          if(!best)return null;
          var offset=visibleTextOffset(best);
          return offset!==null?{path:best.getAttribute('data-cfi'),offset:offset}:null;
        }
        function restoreColumn(n){var target=Math.max(0,Math.min(count()-1,n));var metrics=go(target);return [metrics[0],metrics[1],target];}
        function restoreFallback(fallback){
          if(paged)return restoreColumn(fallback);
          window.scrollTo(0,Math.max(0,fallback));return [0,1];
        }
        function restore(path,offset,fallback,end,explicitJump){
          if(end){
            if(paged)return restoreColumn(count()-1);
            window.scrollTo(0,document.scrollingElement.scrollHeight);return [0,1];
          }
          var e=path?content.querySelector('[data-cfi="'+path+'"]'):null;
          if(e){
            var walker=document.createTreeWalker(e,NodeFilter.SHOW_TEXT),node=null,remaining=Math.max(0,offset),r=null,last=null;
            while(node=walker.nextNode()){
              if(remaining<node.length){var range=document.createRange();range.setStart(node,remaining);range.setEnd(node,Math.min(node.length,remaining+1));r=range.getBoundingClientRect();break;}
              remaining-=node.length;
              if(node.length){var tail=document.createRange();tail.setStart(node,node.length-1);tail.setEnd(node,node.length);last=tail.getBoundingClientRect();}
            }
            // 恰在文字末端仍是合法边界。越界时，显式跳转与段落缺失走同一分支：
            // 书签可使用同模式快照；必须命中字符的标注由宿主回滚。普通进度仍可贴近段尾。
            var matched=!!r||!!last&&remaining===0;
            if(!matched&&explicitJump)return restoreFallback(fallback);
            if((!r||(!r.width&&!r.height))&&last&&(last.width||last.height))r=last;
            if(!r||(!r.width&&!r.height)){var rects=e.getClientRects();r=rects.length?rects[0]:null;}
            if(r){if(paged){
              var pageAtRect=vertical?Math.floor((width()-(r.left+window.scrollX))/width())
                :Math.floor((r.left+window.scrollX)/width());
              var restored=restoreColumn(pageAtRect);restored.push(matched);return restored;
            }window.scrollTo(0,Math.max(0,r.top+window.scrollY-16));return [0,1,0,matched];}
          }
          return restoreFallback(fallback);
        }
        function resize(path,offset,fallback){fitColumns();return restore(path,offset,fallback,false);}
        function illustrationAt(x,y){
          var v=window.visualViewport;
          var e=document.elementFromPoint(v?v.offsetLeft+x*v.width:x*viewW(),v?v.offsetTop+y*v.height:y*viewH());
          var image=e&&e.closest('img[data-epub-preview]');
          var card=!image&&e&&e.closest('.epub-video-card[data-epub-video]');
          var link=!image&&!card&&e&&e.closest('a.epub-illustration');
          var href=link?link.getAttribute('href')||'':'';
          var video=card?card.getAttribute('data-epub-video')||'':'';
          var token=image?image.getAttribute('data-epub-preview')||'':href.startsWith('preview/')?href.slice(8):'';
          if(/^v[0-9]{1,8}$/.test(video))return 'video:'+video;
          return /^[0-9]{1,8}$/.test(token)?'image:'+token:null;
        }
        /* ---- search hit highlight (non-destructive: CSS Highlight first, mark fallback) ---- */
        if(!document.getElementById('ol-hit-style')){
          var st=document.createElement('style');st.id='ol-hit-style';
          st.textContent='::highlight(openleaf-search-hit){background:#ffe08a!important;color:#1a1a1a!important;}'
            +'.ol-search-hit{background:#ffe08a!important;color:#1a1a1a!important;border-radius:2px;}';
          (document.head||document.documentElement).appendChild(st);
        }
        var hitMarks=[];
        function clearHighlight(){
          if(window.CSS&&CSS.highlights){try{CSS.highlights.delete('openleaf-search-hit');}catch(ignored){}}
          for(var i=0;i<hitMarks.length;i++){try{hitMarks[i].replaceWith.apply(hitMarks[i],Array.prototype.slice.call(hitMarks[i].childNodes));}catch(ignored){}}
          hitMarks=[];try{content.normalize();}catch(ignored){}
          return true;
        }
        function nodesIn(path){
          var e=path?content.querySelector('[data-cfi="'+path+'"]'):null;
          if(!e)return [];var out=[],tw=document.createTreeWalker(e,NodeFilter.SHOW_TEXT,null);
          while(tw.nextNode())out.push(tw.currentNode);return out;
        }
        function locate(path,offset,length){
          var nodes=nodesIn(path),seen=0,ranges=[];
          for(var i=0;i<nodes.length;i++){
            var n=nodes[i],len=n.data.length;
            if(seen+len<=offset){seen+=len;continue;}
            var from=Math.max(0,offset-seen),to=Math.min(len,from+Math.max(1,length));
            if(to>from){var r=document.createRange();r.setStart(n,from);r.setEnd(n,to);ranges.push(r);}
            offset+= (to-from);length-=(to-from);
            if(length<=0)break;seen+=len;
          }
          return ranges;
        }
        function highlight(path,offset,length){
          clearHighlight();
          var ranges=locate(path,offset|0,Math.max(1,length|0));
          if(!ranges.length)return 0;
          if(window.CSS&&CSS.highlights){
            try{
              var hl=new Highlight();for(var i=0;i<ranges.length;i++)hl.add(ranges[i]);
              CSS.highlights.set('openleaf-search-hit',hl);
              return ranges.length;
            }catch(ignored){}
          }
          for(var i=0;i<ranges.length;i++){
            try{var m=document.createElement('mark');m.className='ol-search-hit';
              ranges[i].surroundContents(m);hitMarks.push(m);}catch(ignored){}
          }
          return hitMarks.length;
        }
        /* ---- persistent annotations: selection capture + multi-color rendering ---- */
        var annotNames=[],annotMarks=[];
        function selectionInfo(){
          var sel=window.getSelection();
          if(!sel||sel.isCollapsed||!sel.rangeCount)return null;
          var range=sel.getRangeAt(0);
          if(!content.contains(range.startContainer)||!content.contains(range.endContainer))return null;
          var startEl=range.startContainer.nodeType===1?range.startContainer:range.startContainer.parentElement;
          while(startEl&&startEl!==content&&!startEl.hasAttribute('data-cfi'))startEl=startEl.parentElement;
          if(!startEl||startEl===content)return null;
          var before=document.createRange();before.selectNodeContents(startEl);
          try{before.setEnd(range.startContainer,range.startOffset);}catch(invalid){return null;}
          var quote=sel.toString(),length=range.toString().length;
          if(!quote||!quote.trim()||!length)return null;
          return {path:startEl.getAttribute('data-cfi'),offset:before.toString().length,length:length,quote:quote};
        }
        function rangesFrom(path,offset,length){
          var e=path?content.querySelector('[data-cfi="'+path+'"]'):null;
          if(!e||!(length>0))return [];
          var walker=document.createTreeWalker(e,NodeFilter.SHOW_TEXT),n=null,remaining=offset,sn=null,so=0;
          while(n=walker.nextNode()){
            if(remaining<n.data.length){sn=n;so=remaining;break;}
            remaining-=n.data.length;
          }
          if(!sn){
            // 与跳转使用相同的段内边界，失效偏移不能把高亮画到下一段。
            if(remaining>0)return [];
            var fresh=document.createTreeWalker(e,NodeFilter.SHOW_TEXT),last=null;
            while(n=fresh.nextNode())if(n.data.length)last=n;
            if(!last)return [];sn=last;so=last.data.length;
          }
          var all=document.createTreeWalker(content,NodeFilter.SHOW_TEXT),started=false,left=length,en=sn,eo=so;
          while(n=all.nextNode()){
            if(!started){if(n!==sn)continue;started=true;var tail=n.data.length-so;if(left<=tail){eo=so+left;left=0;break;}left-=tail;continue;}
            if(left<=n.data.length){en=n;eo=left;left=0;break;}left-=n.data.length;
          }
          if(left>0)return [];
          var r=document.createRange();
          try{r.setStart(sn,so);r.setEnd(en,eo);}catch(invalid){return [];}
          return [r];
        }
        function markAnnotationText(range,style){
          // Wrapping a range partially inside an inline element throws InvalidStateError.
          // Wrap its individual text runs instead; keep links, emphasis and CFI elements intact.
          var walker=document.createTreeWalker(content,NodeFilter.SHOW_TEXT),node=range.startContainer;
          var last=range.endContainer,start=range.startOffset,end=range.endOffset,slices=[];
          walker.currentNode=node;
          do {
            var from=node===range.startContainer?start:0,to=node===last?end:node.length;
            if(to>from)slices.push([node,from,to]);
            if(node===last)break;
          }while(node=walker.nextNode());
          if(node!==last)return false;
          for(var i=0;i<slices.length;i++){
            var part=slices[i],segment=document.createRange(),mark=document.createElement('mark');
            segment.setStart(part[0],part[1]);segment.setEnd(part[0],part[2]);
            mark.className='ol-annot';mark.style.cssText=style;
            segment.surroundContents(mark);annotMarks.push(mark);
          }
          return slices.length>0;
        }
        function clearAnnotations(){
          if(window.CSS&&CSS.highlights){for(var i=0;i<annotNames.length;i++){try{CSS.highlights.delete(annotNames[i]);}catch(ignored){}}}
          annotNames=[];
          var st=document.getElementById('ol-annot-style');if(st)st.textContent='';
          for(var i=0;i<annotMarks.length;i++){try{annotMarks[i].replaceWith.apply(annotMarks[i],Array.prototype.slice.call(annotMarks[i].childNodes));}catch(ignored){}}
          annotMarks=[];try{content.normalize();}catch(ignored){}
          return true;
        }
        function applyAnnotations(records,expectedGeneration){
          // 执行前自检：bootstrap 重建页面后 pageGeneration 变化，旧章的异步注入直接丢弃。
          if(arguments.length>1&&expectedGeneration!==pageGeneration)return 0;
          clearAnnotations();
          if(!records||!records.length)return 0;
          var st=document.getElementById('ol-annot-style');
          if(!st){st=document.createElement('style');st.id='ol-annot-style';(document.head||document.documentElement).appendChild(st);}
          var css='',applied=0;
          for(var i=0;i<records.length;i++){
            var a=records[i],name='ol-annot-'+i,ranges=rangesFrom(a.path,a.offset|0,a.length|0);
            if(!ranges.length)continue;
            var decl=a.style==='underline'
              ?'text-decoration:underline;text-decoration-color:'+a.color+';text-underline-offset:2px;'
              :a.style==='strikethrough'
                ?'text-decoration:line-through;text-decoration-color:'+a.color+';'
                :'background:'+a.color+';';
            css+='::highlight('+name+'){'+decl+'}';
            if(window.CSS&&CSS.highlights){
              try{var hl=new Highlight();for(var j=0;j<ranges.length;j++)hl.add(ranges[j]);
                CSS.highlights.set(name,hl);annotNames.push(name);applied++;continue;}catch(ignored){}
            }
            var fallbackStyle=a.style==='underline'||a.style==='strikethrough'?'background:transparent;'+decl:decl;
            if(markAnnotationText(ranges[0],fallbackStyle))applied++;
          }
          st.textContent=css;
          return applied;
        }
        window.__openleafReader={capture:capture,restore:restore,resize:resize,turn:turn,go:go,index:index,count:count,illustrationAt:illustrationAt,highlight:highlight,clearHighlight:clearHighlight,selectionInfo:selectionInfo,applyAnnotations:applyAnnotations,clearAnnotations:clearAnnotations};
        return [index(),count()];
        """;
}
