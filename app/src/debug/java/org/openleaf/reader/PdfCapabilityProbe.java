package org.openleaf.reader;

import android.annotation.TargetApi;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.pdf.PdfDocument;
import android.graphics.pdf.PdfRenderer;
import android.graphics.pdf.models.selection.SelectionBoundary;
import android.os.Build;
import android.os.ParcelFileDescriptor;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.file.Files;

/** W15 capability trial, not an app feature or OCR engine. */
@TargetApi(35)
final class PdfCapabilityProbe {
    private static final String ZH = "青简阅读";
    private static final String EN = "OpenLeaf";
    private PdfCapabilityProbe() {}

    static String run(Context app) throws Exception {
        require("org.openleaf.reader.localreaderqa".equals(app.getPackageName()), "isolated QA only");
        File input = File.createTempFile("w15-pdf-", ".pdf", app.getCacheDir());
        try {
            createFixture(input);
            try (ParcelFileDescriptor fd = ParcelFileDescriptor.open(input, ParcelFileDescriptor.MODE_READ_ONLY);
                 PdfRenderer pdf = new PdfRenderer(fd)) {
                require(pdf.getPageCount() == 2, "text and raster controls required");
                RectF match = new RectF();
                try (PdfRenderer.Page page = pdf.openPage(0)) {
                    StringBuilder text = new StringBuilder();
                    for (var part : page.getTextContents()) text.append(part.getText());
                    require(text.toString().contains(ZH) && text.toString().contains(EN), "expected Chinese and Latin text: " + text);
                    var matches = page.searchText(ZH);
                    require(matches.size() == 1 && page.searchText("not-in-this-fixture").isEmpty(), "exact hit and absent query");
                    for (RectF box : matches.get(0).getBounds()) {
                        require(box.width() > 0 && box.height() > 0 && box.left >= 0 && box.top >= 0
                                && box.right <= page.getWidth() && box.bottom <= page.getHeight(), "invalid match rectangle: " + box);
                        match.union(box);
                    }
                    require(!match.isEmpty() && match.left >= 39 && match.right <= 175 && match.top >= 50 && match.bottom <= 105,
                            "match rectangle must align with drawn line: " + match);
                    var selection = page.selectContent(new SelectionBoundary(0), new SelectionBoundary(ZH.length()));
                    require(selection != null && selection.getPage() == 0, "selection belongs to first page");
                    StringBuilder picked = new StringBuilder();
                    for (var part : selection.getSelectedTextContents()) picked.append(part.getText());
                    require(picked.toString().trim().equals(ZH), "unexpected selected text: " + picked);
                }
                int rasterParts;
                try (PdfRenderer.Page page = pdf.openPage(1)) {
                    Bitmap rendered = Bitmap.createBitmap(300, 400, Bitmap.Config.ARGB_8888);
                    try {
                        rendered.eraseColor(Color.WHITE);
                        page.render(rendered, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
                        boolean hasInk = false;
                        for (int y = 50; y < 105 && !hasInk; y++) {
                            for (int x = 39; x < 175; x++) {
                                if (Color.red(rendered.getPixel(x, y)) < 128) { hasInk = true; break; }
                            }
                        }
                        require(hasInk && rendered.getPixel(5, 5) == Color.WHITE, "raster control visibly renders");
                    } finally { rendered.recycle(); }
                    var parts = page.getTextContents();
                    rasterParts = parts.size();
                    StringBuilder text = new StringBuilder();
                    for (var part : parts) text.append(part.getText());
                    int hits = page.searchText(ZH).size();
                    require(text.toString().trim().isEmpty() && hits == 0,
                            "raster control contains text: parts=" + rasterParts + " text=[" + text + "] hits=" + hits);
                }
                return "W15 API=" + Build.VERSION.SDK_INT + " text=zh+en searchRect=" + match
                        + " selection=zh raster=rendered rasterText=absent rasterHits=0 rasterParts=" + rasterParts;
            }
        } finally { Files.deleteIfExists(input.toPath()); }
    }

    private static void createFixture(File input) throws Exception {
        PdfDocument doc = new PdfDocument();
        Bitmap scan = Bitmap.createBitmap(300, 400, Bitmap.Config.ARGB_8888);
        try (FileOutputStream out = new FileOutputStream(input)) {
            Paint ink = new Paint(Paint.ANTI_ALIAS_FLAG);
            ink.setTextSize(30);
            var text = doc.startPage(new PdfDocument.PageInfo.Builder(300, 400, 1).create());
            text.getCanvas().drawText(ZH, 40, 90, ink);
            text.getCanvas().drawText(EN, 40, 160, ink);
            doc.finishPage(text);
            scan.eraseColor(Color.WHITE);
            new Canvas(scan).drawText(ZH, 40, 90, ink);
            var raster = doc.startPage(new PdfDocument.PageInfo.Builder(300, 400, 2).create());
            raster.getCanvas().drawBitmap(scan, 0, 0, null);
            doc.finishPage(raster);
            doc.writeTo(out);
        } finally { doc.close(); scan.recycle(); }
    }

    private static void require(boolean ok, String message) { if (!ok) throw new AssertionError(message); }
}
