package com.arabpixel.webkittyhost;

import android.content.Context;
import android.net.Uri;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * Custom .bin/.elf payloads and HENs added by the user. The files live in filesDir/custom,
 * next to the web snapshot. WebKittyServer injects them into the served site so they show up
 * in the payloads list and in the "Custom" item of the HEN flavor list on the PS4, and survive
 * source updates.
 */
public final class Customs {

    public static final String VIRTUAL_PREFIX = "includes/payloads/Custom/";
    private static final String META = "meta.json";
    private static final Object LOCK = new Object();
    private static final String[] CATEGORIES = {"tools", "homebrew", "linux", "advanced"};
    private static final String[] CATEGORY_LABELS = {"Tools", "Homebrew", "Linux", "Advanced"};

    private Customs() {
    }

    public static final class Payload {
        public String id = "";
        public String file = "";
        public String name = "";
        public String author = "";
        public String description = "";
        public String category = "tools";
        public String specificFW = "";
    }

    public static final class Hen {
        public String id = "";
        public String file = "";
        public String name = "";
    }

    public static final class Data {
        public final List<Payload> payloads = new ArrayList<>();
        public final List<Hen> hens = new ArrayList<>();

        public boolean isEmpty() {
            return payloads.isEmpty() && hens.isEmpty();
        }
    }

    public static File dir(Context ctx) {
        return new File(ctx.getFilesDir(), "custom");
    }

    public static String[] categories() {
        return CATEGORIES.clone();
    }

    public static String categoryLabel(String category) {
        for (int i = 0; i < CATEGORIES.length; i++) {
            if (CATEGORIES[i].equals(category)) {
                return CATEGORY_LABELS[i];
            }
        }
        return CATEGORY_LABELS[0];
    }

    // ---------------------------------------------------------------- storage

    public static Data load(File dir) {
        Data data = new Data();
        File meta = new File(dir, META);
        if (!meta.isFile()) {
            return data;
        }
        try {
            JSONObject root = new JSONObject(readText(meta));
            JSONArray payloads = root.optJSONArray("payloads");
            if (payloads != null) {
                for (int i = 0; i < payloads.length(); i++) {
                    JSONObject o = payloads.optJSONObject(i);
                    if (o == null) {
                        continue;
                    }
                    Payload p = new Payload();
                    p.id = o.optString("id", "");
                    p.file = o.optString("file", "");
                    p.name = o.optString("name", "");
                    p.author = o.optString("author", "Custom");
                    p.description = o.optString("description", "Custom payload");
                    p.category = validCategory(o.optString("category", "tools"));
                    p.specificFW = o.optString("specificFW", "");
                    if (!p.id.isEmpty() && !p.file.isEmpty()) {
                        data.payloads.add(p);
                    }
                }
            }
            JSONArray hens = root.optJSONArray("hens");
            if (hens != null) {
                for (int i = 0; i < hens.length(); i++) {
                    JSONObject o = hens.optJSONObject(i);
                    if (o == null) {
                        continue;
                    }
                    Hen h = new Hen();
                    h.id = o.optString("id", "");
                    h.file = o.optString("file", "");
                    h.name = o.optString("name", "");
                    if (!h.id.isEmpty() && !h.file.isEmpty()) {
                        data.hens.add(h);
                    }
                }
            }
        } catch (Exception e) {
            Logs.add("Could not read the custom list: " + e.getMessage());
        }
        return data;
    }

    private static void save(File dir, Data data) throws Exception {
        dir.mkdirs();
        JSONObject root = new JSONObject();
        JSONArray payloads = new JSONArray();
        for (Payload p : data.payloads) {
            JSONObject o = new JSONObject();
            o.put("id", p.id);
            o.put("file", p.file);
            o.put("name", p.name);
            o.put("author", p.author);
            o.put("description", p.description);
            o.put("category", p.category);
            o.put("specificFW", p.specificFW);
            payloads.put(o);
        }
        root.put("payloads", payloads);
        JSONArray hens = new JSONArray();
        for (Hen h : data.hens) {
            JSONObject o = new JSONObject();
            o.put("id", h.id);
            o.put("file", h.file);
            o.put("name", h.name);
            hens.put(o);
        }
        root.put("hens", hens);

        File tmp = new File(dir, META + ".tmp");
        try (OutputStream out = new FileOutputStream(tmp)) {
            out.write(root.toString().getBytes("UTF-8"));
        }
        File meta = new File(dir, META);
        if (!tmp.renameTo(meta)) {
            meta.delete();
            if (!tmp.renameTo(meta)) {
                tmp.delete();
                throw new IOException("Could not save the custom list");
            }
        }
    }

    // ------------------------------------------------------------------- add

    public static Payload addPayload(Context ctx, Uri uri, String displayName, String name,
                                     String author, String description, String category,
                                     String specificFW) throws Exception {
        synchronized (LOCK) {
            File dir = dir(ctx);
            dir.mkdirs();
            String ext = extensionOf(displayName);
            if (!"bin".equals(ext) && !"elf".equals(ext)) {
                throw new IOException("Pick a .bin or .elf file");
            }
            Data data = load(dir);
            int next = 1;
            for (Payload existing : data.payloads) {
                next = Math.max(next, numberOf(existing.id, "cp") + 1);
            }
            Payload p = new Payload();
            p.id = "cp" + next;
            p.file = p.id + "." + ext;
            p.name = clean(name, baseName(displayName));
            p.author = clean(author, "Custom");
            p.description = clean(description, "Custom payload");
            p.category = validCategory(category);
            p.specificFW = specificFW == null ? "" : specificFW.trim();

            File out = new File(dir, p.file);
            copy(uri, ctx, out);
            data.payloads.add(p);
            try {
                save(dir, data);
            } catch (Exception e) {
                out.delete();
                throw e;
            }
            Logs.add("Added custom payload \"" + p.name + "\" (" + categoryLabel(p.category) + ")");
            return p;
        }
    }

    public static Hen addHen(Context ctx, Uri uri, String displayName, String name) throws Exception {
        synchronized (LOCK) {
            File dir = dir(ctx);
            dir.mkdirs();
            String ext = extensionOf(displayName);
            if (!"bin".equals(ext)) {
                throw new IOException("Pick a .bin file for a HEN");
            }
            Data data = load(dir);
            int next = 1;
            for (Hen existing : data.hens) {
                next = Math.max(next, numberOf(existing.id, "ch") + 1);
            }
            Hen h = new Hen();
            h.id = "ch" + next;
            h.file = h.id + ".bin";
            h.name = clean(name, baseName(displayName));

            File out = new File(dir, h.file);
            copy(uri, ctx, out);
            data.hens.add(h);
            try {
                save(dir, data);
            } catch (Exception e) {
                out.delete();
                throw e;
            }
            Logs.add("Added custom HEN \"" + h.name + "\"");
            return h;
        }
    }

    public static void remove(Context ctx, boolean hen, String id) throws Exception {
        synchronized (LOCK) {
            File dir = dir(ctx);
            Data data = load(dir);
            String removedName = null;
            if (hen) {
                for (int i = 0; i < data.hens.size(); i++) {
                    Hen h = data.hens.get(i);
                    if (h.id.equals(id)) {
                        data.hens.remove(i);
                        removedName = h.name;
                        new File(dir, h.file).delete();
                        break;
                    }
                }
            } else {
                for (int i = 0; i < data.payloads.size(); i++) {
                    Payload p = data.payloads.get(i);
                    if (p.id.equals(id)) {
                        data.payloads.remove(i);
                        removedName = p.name;
                        new File(dir, p.file).delete();
                        break;
                    }
                }
            }
            save(dir, data);
            if (removedName != null) {
                Logs.add("Removed custom " + (hen ? "HEN" : "payload") + " \"" + removedName + "\"");
            }
        }
    }

    private static void copy(Uri uri, Context ctx, File dest) throws IOException {
        InputStream in = ctx.getContentResolver().openInputStream(uri);
        if (in == null) {
            throw new IOException("Could not open the selected file");
        }
        try (InputStream source = in; OutputStream out = new FileOutputStream(dest)) {
            byte[] buffer = new byte[16384];
            int read;
            while ((read = source.read(buffer)) > 0) {
                out.write(buffer, 0, read);
            }
        }
    }

    // ----------------------------------------------------------------- serve

    public static boolean hasFile(Data data, String fileName) {
        for (Payload p : data.payloads) {
            if (p.file.equals(fileName)) {
                return true;
            }
        }
        for (Hen h : data.hens) {
            if (h.file.equals(fileName)) {
                return true;
            }
        }
        return false;
    }

    /** Script appended to payloadsList.js so the custom payloads show as cards in the site. */
    public static String payloadsScript(Data data) throws JSONException {
        if (data.payloads.isEmpty()) {
            return null;
        }
        JSONArray items = new JSONArray();
        for (Payload p : data.payloads) {
            JSONObject o = new JSONObject();
            o.put("id", "Custom_" + p.id);
            o.put("name", esc(p.name));
            o.put("author", esc(p.author));
            o.put("description", esc(p.description));
            o.put("specificFW", esc(p.specificFW));
            o.put("category", p.category);
            o.put("src", "./" + VIRTUAL_PREFIX + p.file);
            items.put(o);
        }
        return "\n;(function(){if(typeof payloadsList==='undefined')return;var c=" + items.toString()
                + ";for(var i=0;i<c.length;i++)payloadsList.push(c[i]);})();\n";
    }

    /**
     * Script appended to HENs.js. Adds a "Custom" choice to the HEN flavor list on both screens
     * and a small picker below it. The picker lists the custom payloads and custom HENs that were
     * added from the phone; picking one makes it the jailbreak payload.
     */
    public static String hensScript(Data data) throws JSONException {
        if (data.hens.isEmpty() && data.payloads.isEmpty()) {
            return null;
        }
        JSONArray options = new JSONArray();
        for (Payload p : data.payloads) {
            JSONObject o = new JSONObject();
            o.put("src", "./" + VIRTUAL_PREFIX + p.file);
            o.put("label", p.name + " (payload)");
            options.put(o);
        }
        for (Hen h : data.hens) {
            JSONObject o = new JSONObject();
            o.put("src", "./" + VIRTUAL_PREFIX + h.file);
            o.put("label", h.name + " (HEN)");
            options.put(o);
        }
        StringBuilder js = new StringBuilder();
        js.append("\n;(function(){\n");
        js.append("var OPTIONS=").append(options.toString()).append(";\n");
        js.append("var FLAVOR='Custom';\n");
        js.append("function currentSrc(){\n");
        js.append("  var stored=storage.getString('customHen','');\n");
        js.append("  for(var i=0;i<OPTIONS.length;i++){if(OPTIONS[i].src===stored)return stored;}\n");
        js.append("  return OPTIONS.length?OPTIONS[0].src:null;\n");
        js.append("}\n");
        js.append("function buildFlavorLabel(inputName,labelId,big){\n");
        js.append("  var label=document.createElement('label');\n");
        js.append("  label.id=labelId;\n");
        js.append("  label.className=big")
                .append("?'flex items-center px-4 py-2 rounded-lg bg-gray-700/60 hover:bg-gray-700 transition-colors cursor-pointer shadow border-2 border-transparent focus-within:border-blue-500 w-full sm:w-auto mb-2 sm:mb-0'")
                .append(":'flex items-center px-2 py-1 rounded bg-gray-700/60 hover:bg-gray-700 cursor-pointer shadow border-2 border-transparent focus-within:border-blue-500';\n");
        js.append("  var input=document.createElement('input');\n");
        js.append("  input.type='radio';input.name=inputName;input.value=FLAVOR;\n");
        js.append("  input.className=big?'accent-blue-500 w-5 h-5 ml-3 focus:ring-2 focus:ring-blue-400':'accent-blue-500 w-4 h-4 ml-2';\n");
        js.append("  input.onchange=function(){saveJbFlavor(input.name,input.value);};\n");
        js.append("  var span=document.createElement('span');\n");
        js.append("  span.className=big?'text-lg font-semibold text-white/90 select-none':'text-base font-semibold text-white/90 select-none';\n");
        js.append("  span.textContent='Custom';\n");
        js.append("  label.appendChild(input);label.appendChild(span);\n");
        js.append("  return label;\n");
        js.append("}\n");
        js.append("function buildPanel(suffix){\n");
        js.append("  var panel=document.createElement('div');\n");
        js.append("  panel.id='wkCustomPanel'+suffix;\n");
        js.append("  panel.style.display='none';\n");
        js.append("  panel.style.marginTop='12px';\n");
        js.append("  var title=document.createElement('p');\n");
        js.append("  title.textContent='Choose a custom payload:';title.style.color='rgba(255,255,255,0.8)';title.style.fontSize='0.85rem';title.style.marginBottom='6px';\n");
        js.append("  panel.appendChild(title);\n");
        js.append("  var row=document.createElement('div');\n");
        js.append("  row.style.display='flex';row.style.flexWrap='wrap';row.style.justifyContent='center';row.style.gap='6px';\n");
        js.append("  for(var i=0;i<OPTIONS.length;i++){\n");
        js.append("    (function(opt){\n");
        js.append("      var btn=document.createElement('button');\n");
        js.append("      btn.type='button';btn.className='wk-custom-hen-option';btn.setAttribute('data-src',opt.src);\n");
        js.append("      btn.textContent=opt.label;\n");
        js.append("      btn.style.padding='6px 10px';btn.style.borderRadius='8px';btn.style.border='2px solid transparent';btn.style.background='rgba(55,65,81,0.7)';btn.style.color='#fff';btn.style.fontSize='0.85rem';btn.style.cursor='pointer';\n");
        js.append("      btn.onclick=function(){pick(opt.src);};\n");
        js.append("      row.appendChild(btn);\n");
        js.append("    })(OPTIONS[i]);\n");
        js.append("  }\n");
        js.append("  panel.appendChild(row);\n");
        js.append("  return panel;\n");
        js.append("}\n");
        js.append("function syncSelected(){\n");
        js.append("  var cur=currentSrc();\n");
        js.append("  var btns=document.querySelectorAll('.wk-custom-hen-option');\n");
        js.append("  for(var i=0;i<btns.length;i++){\n");
        js.append("    var b=btns[i];\n");
        js.append("    if(b.getAttribute('data-src')===cur){b.style.borderColor='#3b82f6';b.style.background='rgba(37,99,235,0.45)';}\n");
        js.append("    else{b.style.borderColor='transparent';b.style.background='rgba(55,65,81,0.7)';}\n");
        js.append("  }\n");
        js.append("}\n");
        js.append("function syncPanels(){\n");
        js.append("  var flavor=(typeof user!=='undefined'&&user.currentJbFlavor)?user.currentJbFlavor:storage.getString('jailbreakFlavor',DEFAULT_HEN);\n");
        js.append("  var show=(flavor===FLAVOR);\n");
        js.append("  var ids=['wkCustomPanelInitial','wkCustomPanelExploit'];\n");
        js.append("  for(var i=0;i<ids.length;i++){\n");
        js.append("    var p=document.getElementById(ids[i]);\n");
        js.append("    if(p)p.style.display=show?'block':'none';\n");
        js.append("  }\n");
        js.append("  if(show)syncSelected();\n");
        js.append("}\n");
        js.append("function checkCustomRadios(){\n");
        js.append("  var radios=document.querySelectorAll('input[name=\"hen\"], input[name=\"hen2\"]');\n");
        js.append("  for(var i=0;i<radios.length;i++){radios[i].checked=(radios[i].value===FLAVOR);}\n");
        js.append("}\n");
        js.append("function pick(src){\n");
        js.append("  storage.set('customHen',src);\n");
        js.append("  storage.set('jailbreakFlavor',FLAVOR);\n");
        js.append("  if(typeof user!=='undefined')user.currentJbFlavor=FLAVOR;\n");
        js.append("  checkCustomRadios();\n");
        js.append("  chooseHEN();\n");
        js.append("  syncPanels();\n");
        js.append("}\n");
        js.append("var _origSave=(typeof saveJbFlavor==='function')?saveJbFlavor:null;\n");
        js.append("if(_origSave){\n");
        js.append("  saveJbFlavor=function(name,value){\n");
        js.append("    _origSave(name,value);\n");
        js.append("    syncPanels();\n");
        js.append("  };\n");
        js.append("}\n");
        js.append("var _origChooseHEN=(typeof chooseHEN==='function')?chooseHEN:null;\n");
        js.append("chooseHEN=function(){\n");
        js.append("  var v=(typeof user!=='undefined')?user.currentJbFlavor:null;\n");
        js.append("  if(v===FLAVOR){\n");
        js.append("    var s=currentSrc();\n");
        js.append("    if(s){storage.session.set('payload_path',s);return;}\n");
        js.append("  }\n");
        js.append("  if(_origChooseHEN)_origChooseHEN();\n");
        js.append("};\n");
        js.append("var _origUpdate=(typeof updateHenFlavorVisibility==='function')?updateHenFlavorVisibility:null;\n");
        js.append("if(_origUpdate){\n");
        js.append("  updateHenFlavorVisibility=function(fw){\n");
        js.append("    var wanted=(typeof storage!=='undefined')?storage.getString('jailbreakFlavor',DEFAULT_HEN):null;\n");
        js.append("    _origUpdate(fw);\n");
        js.append("    if(wanted===FLAVOR){\n");
        js.append("      if(typeof user!=='undefined')user.currentJbFlavor=FLAVOR;\n");
        js.append("      storage.set('jailbreakFlavor',FLAVOR);\n");
        js.append("      checkCustomRadios();\n");
        js.append("    }\n");
        js.append("  };\n");
        js.append("}\n");
        js.append("function addAll(){\n");
        js.append("  try{\n");
        js.append("    var nexInitial=document.getElementById('nexHEN-label-initial');\n");
        js.append("    var initialRow=nexInitial?nexInitial.parentNode:null;\n");
        js.append("    if(initialRow&&!document.getElementById('wk-custom-flavor-initial')){\n");
        js.append("      initialRow.appendChild(buildFlavorLabel('hen','wk-custom-flavor-initial',true));\n");
        js.append("      initialRow.parentNode.insertBefore(buildPanel('Initial'),initialRow.nextSibling);\n");
        js.append("    }\n");
        js.append("    var nexExploit=document.getElementById('nexHEN-label-exploit');\n");
        js.append("    var exploitRow=nexExploit?nexExploit.parentNode:document.getElementById('henSelection');\n");
        js.append("    if(exploitRow&&!document.getElementById('wk-custom-flavor-exploit')){\n");
        js.append("      exploitRow.appendChild(buildFlavorLabel('hen2','wk-custom-flavor-exploit',false));\n");
        js.append("      exploitRow.parentNode.insertBefore(buildPanel('Exploit'),exploitRow.nextSibling);\n");
        js.append("    }\n");
        js.append("  }catch(e){}\n");
        js.append("  syncPanels();\n");
        js.append("}\n");
        js.append("if(document.readyState==='loading'){document.addEventListener('DOMContentLoaded',addAll);}else{addAll();}\n");
        js.append("})();\n");
        return js.toString();
    }

    /** Stable token that changes when a custom item or its details change. */
    public static String fingerprint(Data data) {
        StringBuilder sb = new StringBuilder();
        for (Payload p : data.payloads) {
            sb.append("p|").append(p.id).append('|').append(p.name).append('|').append(p.author)
                    .append('|').append(p.description).append('|').append(p.category)
                    .append('|').append(p.specificFW).append('|').append(p.file).append('\n');
        }
        for (Hen h : data.hens) {
            sb.append("h|").append(h.id).append('|').append(h.name).append('|').append(h.file).append('\n');
        }
        return Integer.toHexString(sb.toString().hashCode());
    }

    /**
     * Adds the custom cache entry and a token comment to an AppCache manifest. The token makes
     * the PS4 browser notice the change and re-download the list scripts and the custom files.
     */
    public static String patchManifest(String manifest, Data data) {
        if (data.isEmpty()) {
            return manifest;
        }
        StringBuilder add = new StringBuilder();
        for (Payload p : data.payloads) {
            add.append("../../../").append(VIRTUAL_PREFIX).append(p.file).append('\n');
        }
        for (Hen h : data.hens) {
            add.append("../../../").append(VIRTUAL_PREFIX).append(h.file).append('\n');
        }
        String token = "\n# webkitty-host-custom " + fingerprint(data) + "\n";
        int firstBreak = manifest.indexOf('\n');
        String out = firstBreak >= 0
                ? manifest.substring(0, firstBreak + 1) + token + manifest.substring(firstBreak + 1)
                : manifest + token;
        int network = out.indexOf("\nNETWORK:");
        if (network < 0) {
            network = out.indexOf("NETWORK:");
        }
        if (network >= 0) {
            return out.substring(0, network) + "\n" + add + out.substring(network);
        }
        return out + "\n" + add;
    }

    /** e.g. "Kept 2 custom payloads and 1 custom HEN" — used after a source update. */
    public static String keptNote(Context ctx) {
        Data data = load(dir(ctx));
        if (data.isEmpty()) {
            return "";
        }
        int payloads = data.payloads.size();
        int hens = data.hens.size();
        StringBuilder sb = new StringBuilder("Kept ");
        if (payloads > 0) {
            sb.append(payloads).append(payloads == 1 ? " custom payload" : " custom payloads");
        }
        if (payloads > 0 && hens > 0) {
            sb.append(" and ");
        }
        if (hens > 0) {
            sb.append(hens).append(hens == 1 ? " custom HEN" : " custom HENs");
        }
        return sb.toString();
    }

    /** Short description for the app UI. */
    public static String summary(Context ctx) {
        Data data = load(dir(ctx));
        if (data.isEmpty()) {
            return "No custom files yet.";
        }
        StringBuilder sb = new StringBuilder();
        for (Payload p : data.payloads) {
            if (sb.length() > 0) {
                sb.append('\n');
            }
            sb.append("Payload: ").append(p.name).append(" (").append(categoryLabel(p.category)).append(')');
        }
        for (Hen h : data.hens) {
            if (sb.length() > 0) {
                sb.append('\n');
            }
            sb.append("HEN: ").append(h.name);
        }
        return sb.toString();
    }

    // --------------------------------------------------------------- helpers

    public static String baseName(String displayName) {
        String name = displayName == null ? "" : displayName.trim();
        int slash = Math.max(name.lastIndexOf('/'), name.lastIndexOf('\\'));
        if (slash >= 0) {
            name = name.substring(slash + 1);
        }
        int dot = name.lastIndexOf('.');
        if (dot > 0) {
            name = name.substring(0, dot);
        }
        return name.isEmpty() ? "Custom" : name;
    }

    public static String extensionOf(String displayName) {
        String name = displayName == null ? "" : displayName.trim();
        int dot = name.lastIndexOf('.');
        if (dot < 0 || dot == name.length() - 1) {
            return "";
        }
        return name.substring(dot + 1).toLowerCase(java.util.Locale.US);
    }

    private static String clean(String value, String fallback) {
        if (value == null) {
            return fallback;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? fallback : trimmed;
    }

    private static String validCategory(String category) {
        for (String known : CATEGORIES) {
            if (known.equals(category)) {
                return known;
            }
        }
        return CATEGORIES[0];
    }

    private static int numberOf(String id, String prefix) {
        if (id == null || !id.startsWith(prefix)) {
            return 0;
        }
        try {
            return Integer.parseInt(id.substring(prefix.length()));
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private static String esc(String s) {
        if (s == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder(s.length() + 16);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '&':
                    sb.append("&amp;");
                    break;
                case '<':
                    sb.append("&lt;");
                    break;
                case '>':
                    sb.append("&gt;");
                    break;
                case '"':
                    sb.append("&quot;");
                    break;
                case '\'':
                    sb.append("&#39;");
                    break;
                default:
                    sb.append(c);
            }
        }
        return sb.toString();
    }

    private static String readText(File file) throws IOException {
        try (InputStream in = new FileInputStream(file)) {
            byte[] buffer = new byte[8192];
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            int read;
            while ((read = in.read(buffer)) > 0) {
                out.write(buffer, 0, read);
            }
            return new String(out.toByteArray(), "UTF-8");
        }
    }
}
