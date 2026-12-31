#!/usr/bin/env python3
"""wearenear.app ana sayfasını tüm dillerde üretir.

Kullanım:  python3 tools/site/build.py
Metinler:  tools/site/i18n/<dil>.json   Şablon: template.html   Stil: style.css
Çıktı:     docs/index.html (tr), docs/<dil>/index.html, docs/sitemap.xml, docs/robots.txt
"""
import json, re, html
from pathlib import Path

HERE = Path(__file__).resolve().parent
DOCS = HERE.parent.parent / "docs"
BASE = "https://wearenear.app"
ORDER = ["tr", "en", "fr", "de", "it", "ar"]   # menüdeki sıra
DEFAULT = "tr"                                  # kök adres
X_DEFAULT = "en"                                # eşleşmeyen diller için

langs = {c: json.loads((HERE / "i18n" / f"{c}.json").read_text(encoding="utf-8")) for c in ORDER}
tpl = (HERE / "template.html").read_text(encoding="utf-8")
css = (HERE / "style.css").read_text(encoding="utf-8").strip("\n")

def path(c):
    return "/" if c == DEFAULT else f"/{c}/"

def url(c):
    return BASE + path(c)

for c in ORDER:
    t = langs[c]
    v = {k: val for k, val in t.items() if not k.startswith("_")}
    v["css"] = css
    for k in ("remind_title", "share_text", "copied"):
        v[k + "_js"] = json.dumps(t[k], ensure_ascii=False).replace("</", "<\\/")
    v["url"] = url(c)
    v["home"] = path(c)
    v["is_root"] = "true" if c == DEFAULT else "false"
    sfx = "" if c == DEFAULT else f"-{c}"
    v["film_full"], v["film_30"], v["film_15"] = f"/media/karakolda{sfx}.mp4", f"/media/karakolda-30sn{sfx}.mp4", f"/media/karakolda-15sn{sfx}.mp4"
    v["film_poster"] = f"/media/karakolda-kapak{sfx}.jpg"
    v["hero_src"], v["hero_poster"] = f"/media/giris-ekip{sfx}.mp4", f"/media/giris-ekip-kapak{sfx}.jpg"
    v["film2_poster"] = f"/media/sirabizde-kapak{sfx}.jpg"
    # Sıra Bizde: her dilde 30 sn (önerilen), tam film ve 15 sn (Türkçe sesli; diğer dillerde konuşmasız, altyazılı)
    btn = lambda src, lab, on: (f'<button type="button"{" class=\"on\"" if on else ""} data-src="{src}" aria-pressed="{"true" if on else "false"}">{lab}</button>')
    v["film2_src"] = f"/media/sirabizde{sfx}.mp4"
    v["film2_versions"] = (f'<div class="versions" role="group" aria-label="{t["versions_aria"]}">'
                           + btn(f"/media/sirabizde{sfx}.mp4", re.sub(r"\d+", "63", t["v_full"]), True)
                           + btn(f"/media/sirabizde-30sn{sfx}.mp4", t["v_30"], False)
                           + btn(f"/media/sirabizde-15sn{sfx}.mp4", t["v_15"], False) + "</div>")
    # Dolandırıcının Kötü Günü: 30 sn (önerilen), tam film ve 15 sn
    v["film3_poster"] = f"/media/kotugun-kapak{sfx}.jpg"
    v["film3_src"] = f"/media/kotugun{sfx}.mp4"
    v["film3_versions"] = (f'<div class="versions" role="group" aria-label="{t["versions_aria"]}">'
                           + btn(f"/media/kotugun{sfx}.mp4", re.sub(r"\d+", "39", t["v_full"]), True)
                           + btn(f"/media/kotugun-30sn{sfx}.mp4", t["v_30"], False)
                           + btn(f"/media/kotugun-15sn{sfx}.mp4", t["v_15"], False) + "</div>")
    v["share_url"] = url(c)
    v["privacy_url"] = "/privacy/" if c == DEFAULT else "/privacy/#en"
    v["support_url"] = "/support/" if c == DEFAULT else "/support/#en"
    v["hreflang"] = "\n".join(
        [f'<link rel="alternate" hreflang="{o}" href="{url(o)}">' for o in ORDER]
        + [f'<link rel="alternate" hreflang="x-default" href="{url(X_DEFAULT)}">'])
    v["og_alternates"] = "\n".join(
        f'<meta property="og:locale:alternate" content="{langs[o]["og_locale"]}">' for o in ORDER if o != c)
    items = "".join(
        f'<li><a href="{path(o)}" hreflang="{o}" lang="{o}"{" aria-current=\"page\"" if o == c else ""}>{langs[o]["_name"]}</a></li>'
        for o in ORDER)
    v["lang_menu"] = (f'<details class="lang"><summary aria-label="{html.escape(t["lang_label"])}">🌐 {c.upper()}</summary>'
                      f'<ul>{items}</ul></details>')
    v["footer_langs"] = " ".join(
        f'<a href="{path(o)}" hreflang="{o}" lang="{o}">{langs[o]["_name"]}</a>' for o in ORDER)
    v["avail"] = f'<div class="avail" role="note"><div class="wrap">{t["avail"]}</div></div>' if t.get("avail") else ""
    if t.get("play_url"):
        play = (f'<a class="btn play" href="{t["play_url"]}" target="_blank" rel="noopener">'
                f'<span aria-hidden="true">▶</span> {t["play_cta"]}</a>')
        v["play_btn"] = v["play_btn_cta"] = play
    else:
        v["play_btn"] = f'<span class="btn soon" title="{t["soon_title"]}">Google Play · {t["soon"]}</span>'
        v["play_btn_cta"] = f'<span class="btn soon" style="color:#fff;">Google Play · {t["soon"]}</span>'
    # "WeAreNear ne işe yarar?" sesli anlatım videosu ve telefon markasına göre kurulum rehberleri: yalnızca Türkçe
    if t.get("product_h2"):
        v["product_section"] = (
            '  <section class="film product" id="nasil-calisir">\n    <div class="wrap">\n      <div>\n'
            f'        <span class="eyebrow">{t["product_eyebrow"]}</span>\n        <h2>{t["product_h2"]}</h2>\n'
            f'        <p class="lead">{t["product_lead"]}</p>\n        <ul class="checks">'
            + "".join(f"<li>{x}</li>" for x in t["product_points"]) + "</ul>\n      </div>\n"
            '      <div class="filmbox"><div class="player"><video src="/media/nasil-calisir.mp4" poster="/media/nasil-calisir-kapak.jpg" '
            f'controls preload="none" playsinline aria-label="{t["product_aria"]}"></video></div></div>\n'
            "    </div>\n  </section>")
        v["setup_links"] = f'<p class="guides">{t["setup_links"]}</p>'
    else:
        v["product_section"] = v["setup_links"] = ""
    for k in ("product_eyebrow", "product_h2", "product_lead", "product_points", "product_aria"):
        v.pop(k, None)
    v.pop("lang_label", None)

    out = re.sub(r"\{\{(\w+)\}\}", lambda m: v[m.group(1)] if m.group(1) in v else m.group(0), tpl)
    left = re.findall(r"\{\{\w+\}\}", out)
    if left:
        raise SystemExit(f"{c}: doldurulmamış alanlar: {sorted(set(left))}")
    unused = (set(t) - {k for k in t if k.startswith("_")} - set(re.findall(r"\{\{(\w+)\}\}", tpl))
              - {"lang_label", "avail", "product_eyebrow", "product_h2", "product_lead", "product_points", "product_aria"})
    if unused:
        print(f"uyarı {c}: şablonda kullanılmayan anahtarlar: {sorted(unused)}")
    dest = DOCS / ("index.html" if c == DEFAULT else f"{c}/index.html")
    dest.parent.mkdir(parents=True, exist_ok=True)
    dest.write_text(out, encoding="utf-8")
    print("yazıldı", dest.relative_to(DOCS.parent))

# Site haritası (dil alternatifleriyle) ve robots.txt
alts = "".join(f'\n    <xhtml:link rel="alternate" hreflang="{o}" href="{url(o)}"/>' for o in ORDER) + \
       f'\n    <xhtml:link rel="alternate" hreflang="x-default" href="{url(X_DEFAULT)}"/>'
entries = "".join(f"\n  <url>\n    <loc>{url(c)}</loc>{alts}\n  </url>" for c in ORDER)
entries += "".join(f"\n  <url>\n    <loc>{BASE}/{p}/</loc>\n  </url>" for p in ("privacy", "support", "kurulum/xiaomi", "kurulum/samsung", "veri-silme"))
(DOCS / "sitemap.xml").write_text(
    '<?xml version="1.0" encoding="UTF-8"?>\n<urlset xmlns="http://www.sitemaps.org/schemas/sitemap/0.9" '
    'xmlns:xhtml="http://www.w3.org/1999/xhtml">' + entries + "\n</urlset>\n", encoding="utf-8")
(DOCS / "robots.txt").write_text(f"User-agent: *\nAllow: /\nSitemap: {BASE}/sitemap.xml\n", encoding="utf-8")
print("yazıldı docs/sitemap.xml, docs/robots.txt")
