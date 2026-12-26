import os
import sys
import ipaddress
import logging
import socket
from urllib.parse import urlparse

# Configure GTK DLL directory for WeasyPrint on Windows
if sys.platform == 'win32':
    gtk_paths = [
        os.path.join(os.path.dirname(os.path.dirname(os.path.abspath(__file__))), 'gtk3', 'bin'),
        r'C:\Program Files\GTK3-Runtime Win64\bin'
    ]
    for path in gtk_paths:
        if os.path.exists(path):
            os.environ['WEASYPRINT_DLL_DIRECTORIES'] = path
            os.environ['PATH'] = path + os.pathsep + os.environ.get('PATH', '')
            break

from weasyprint import HTML, CSS, default_url_fetcher

logger = logging.getLogger(__name__)


def safe_weasyprint_url_fetcher(url: str, timeout: int = 5, ssl_context=None):
    """Bloquea SSRF y acceso al sistema de archivos local durante compilación WeasyPrint."""
    if not url:
        raise ValueError("Empty URL in WeasyPrint fetcher")
    lower = url.strip().lower()
    if lower.startswith("data:"):
        if lower.startswith("data:image/png") or lower.startswith("data:image/jpeg") or lower.startswith("data:image/webp") or lower.startswith("data:image/svg+xml"):
            return default_url_fetcher(url, timeout=timeout, ssl_context=ssl_context)
        raise ValueError(f"Blocked unsafe data URI scheme in WeasyPrint: {url[:40]}")

    parsed = urlparse(url)
    scheme = (parsed.scheme or "").lower()
    if scheme not in ("http", "https"):
        raise ValueError(f"Blocked URL scheme '{scheme}' in WeasyPrint")

    host = (parsed.hostname or "").lower()
    if not host or host in ("localhost", "metadata.google.internal", "metadata", "169.254.169.254") or host.endswith(".local") or host.endswith(".internal"):
        raise ValueError(f"Blocked private/metadata host '{host}' in WeasyPrint (SSRF)")

    try:
        addr_infos = socket.getaddrinfo(host, None)
        for info in addr_infos:
            ip_str = info[4][0]
            ip_obj = ipaddress.ip_address(ip_str)
            if ip_obj.is_private or ip_obj.is_loopback or ip_obj.is_link_local or ip_obj.is_multicast or ip_obj.is_reserved or ip_obj.is_unspecified:
                raise ValueError(f"Blocked reserved/private IP '{ip_str}' for host '{host}' (SSRF)")
    except ValueError:
        raise
    except Exception as ex:
        raise ValueError(f"Cannot resolve host '{host}' in WeasyPrint: {ex}")

    return default_url_fetcher(url, timeout=timeout, ssl_context=ssl_context)

# CSS Paged Media premium para WeasyPrint (Estilo Corporativo Enterprise)
CSS_ESTILOS = """
@page {
    size: letter;
    margin: 25mm 20mm 20mm 20mm;
    @top-center {
        content: "BPM INTELIGENTE ENTERPRISE — DOCUMENTO DE TRÁMITE";
        font-family: 'Helvetica Neue', Helvetica, Arial, sans-serif;
        font-size: 7pt;
        font-weight: bold;
        color: #94a3b8;
        border-bottom: 0.5px solid #e2e8f0;
        width: 100%;
        padding-bottom: 5px;
    }
    @bottom-right {
        content: "Página " counter(page) " de " counter(pages);
        font-family: 'Helvetica Neue', Helvetica, Arial, sans-serif;
        font-size: 8pt;
        font-weight: 500;
        color: #64748b;
    }
    @bottom-left {
        content: "CONFIDENCIAL — CONTROL DE AUDITORÍA";
        font-family: 'Helvetica Neue', Helvetica, Arial, sans-serif;
        font-size: 7pt;
        font-weight: bold;
        color: #94a3b8;
    }
}

body {
    font-family: 'Helvetica Neue', Helvetica, Arial, sans-serif;
    color: #1e293b;
    line-height: 1.6;
    font-size: 10.5pt;
}

h1 {
    font-size: 20pt;
    color: #0f172a;
    font-weight: 800;
    margin-top: 0;
    margin-bottom: 15px;
    border-bottom: 2px solid #3b82f6;
    padding-bottom: 8px;
    page-break-after: avoid;
}

h2 {
    font-size: 14pt;
    color: #1e293b;
    font-weight: 700;
    margin-top: 25px;
    margin-bottom: 12px;
    border-bottom: 1px solid #e2e8f0;
    padding-bottom: 5px;
    page-break-after: avoid;
}

h3 {
    font-size: 11pt;
    color: #334155;
    font-weight: 700;
    margin-top: 20px;
    margin-bottom: 10px;
    page-break-after: avoid;
}

p {
    margin-top: 0;
    margin-bottom: 12px;
    text-align: justify;
}

ul, ol {
    margin-top: 0;
    margin-bottom: 15px;
    padding-left: 20px;
}

li {
    margin-bottom: 6px;
}

table {
    width: 100%;
    border-collapse: collapse;
    margin-top: 15px;
    margin-bottom: 20px;
    page-break-inside: avoid;
}

th {
    background-color: #f1f5f9;
    color: #0f172a;
    font-weight: 700;
    text-align: left;
    padding: 8px 10px;
    border: 1px solid #cbd5e1;
    font-size: 9.5pt;
}

td {
    padding: 8px 10px;
    border: 1px solid #e2e8f0;
    font-size: 9.5pt;
}

blockquote {
    margin: 15px 0;
    padding: 10px 15px;
    background-color: #f8fafc;
    border-left: 4px solid #6366f1;
    color: #475569;
    font-style: italic;
}

pre, code {
    font-family: Consolas, Monaco, 'Andale Mono', monospace;
    font-size: 9pt;
    background-color: #f8fafc;
    border: 1px solid #e2e8f0;
    border-radius: 4px;
    padding: 2px 4px;
}

pre {
    padding: 10px;
    overflow: auto;
    white-space: pre-wrap;
    margin: 15px 0;
}

.signature-area {
    margin-top: 50px;
    page-break-inside: avoid;
}

.signature-row {
    display: flex;
    justify-content: space-between;
    margin-top: 40px;
}

.signature-box {
    width: 45%;
    text-align: center;
    border-top: 1px solid #cbd5e1;
    padding-top: 8px;
    font-size: 9pt;
    color: #64748b;
}

.crypto-seal-box {
    margin-top: 28px;
    padding: 12px 14px;
    border: 1px solid #cbd5e1;
    border-left: 4px solid #0f172a;
    border-radius: 6px;
    background-color: #f8fafc;
    page-break-inside: avoid;
    display: flex;
    justify-content: space-between;
    align-items: center;
    gap: 14px;
}

.crypto-seal-info {
    font-size: 8pt;
    color: #334155;
    line-height: 1.45;
    flex: 1;
}

.crypto-seal-info code {
    font-size: 7.5pt;
    word-break: break-all;
}

.crypto-qr {
    width: 92px;
    height: 92px;
    flex-shrink: 0;
}
"""


def _generar_qr_svg(texto: str) -> str:
    """Genera un QR SVG inline usando qrcode si está disponible, o un patrón determinista SVG fallback."""
    if not texto:
        return ""
    try:
        import qrcode
        import qrcode.image.svg
        import io
        qr = qrcode.QRCode(box_size=3, border=1)
        qr.add_data(texto)
        qr.make(fit=True)
        img = qr.make_image(image_factory=qrcode.image.svg.SvgPathImage)
        buf = io.BytesIO()
        img.save(buf)
        svg = buf.getvalue().decode("utf-8", errors="ignore")
        return svg
    except Exception:
        import hashlib
        digest = hashlib.sha256(texto.encode("utf-8")).digest()
        cells = []
        size = 11
        for r in range(size):
            for c in range(size):
                byte_val = digest[(r * size + c) % len(digest)]
                if (byte_val & (1 << ((r + c) % 8))) != 0:
                    cells.append(f'<rect x="{c * 8 + 4}" y="{r * 8 + 4}" width="7" height="7" fill="#0f172a"/>')
        return f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 96 96" width="92" height="92">{"".join(cells)}</svg>'


def compilar_html_a_pdf(
    contenido_html: str,
    tramite_id: str | None = None,
    codigo_seguimiento: str | None = None,
    documento_id: str | None = None,
    verify_url: str | None = None,
    firmantes: list | None = None,
) -> bytes:
    try:
        import hashlib
        import html as html_lib
        logger.info("Iniciando compilación WeasyPrint...")

        # Envolver en estructura HTML básica si no la tiene
        if "<html" not in contenido_html.lower():
            contenido_html = f"<html><body>{contenido_html}</body></html>"

        # Añadir bloque de firma corporativa al final del documento si no está presente
        if "signature-area" not in contenido_html:
            firma_html = """
            <div class="signature-area">
                <div class="signature-row">
                    <div class="signature-box">
                        <strong>Firma del Solicitante / Cliente</strong><br/>
                        Documento Registrado Digitalmente
                    </div>
                    <div class="signature-box">
                        <strong>Firma de Administración / Gerencia</strong><br/>
                        BPM Inteligente Enterprise Certificado
                    </div>
                </div>
            </div>
            """
            if "</body>" in contenido_html:
                contenido_html = contenido_html.replace("</body>", f"{firma_html}</body>")
            else:
                contenido_html += firma_html

        # Sello Criptográfico y QR verificable (Pilar 4)
        if verify_url or documento_id or firmantes:
            source_digest = hashlib.sha256(contenido_html.encode("utf-8")).hexdigest()
            qr_target = verify_url or (documento_id or source_digest)
            qr_svg = _generar_qr_svg(qr_target)

            firmantes_html = ""
            if firmantes:
                items = "".join(
                    f"<li><strong>{html_lib.escape(str(f.get('nombre', 'Funcionario')))}</strong> "
                    f"({html_lib.escape(str(f.get('actividad', 'Etapa')))}) — "
                    f"<code>{html_lib.escape(str(f.get('hashFirma', ''))[:18])}...</code></li>"
                    for f in firmantes
                )
                firmantes_html = f"<div style='margin-top:6px;'><strong>Firmas Electrónicas Registradas:</strong><ul style='margin:3px 0 0 16px;padding:0;'>{items}</ul></div>"

            seal_html = f"""
            <div class="crypto-seal-box">
                <div class="crypto-seal-info">
                    <strong>SELLO DE AUTENTICIDAD CRIPTOGRÁFICA — BPM INTELIGENTE</strong><br/>
                    <span>Trámite: <strong>{html_lib.escape(str(codigo_seguimiento or tramite_id or 'N/A'))}</strong></span>
                    {f" | <span>ID Doc: <code>{html_lib.escape(str(documento_id))}</code></span>" if documento_id else ""}<br/>
                    <span>Huella Digital Base (SHA-256): <code>{source_digest}</code></span><br/>
                    <span>Verificar en: <code>{html_lib.escape(str(qr_target))}</code></span>
                    {firmantes_html}
                </div>
                <div class="crypto-qr">{qr_svg}</div>
            </div>
            """
            if "</body>" in contenido_html:
                contenido_html = contenido_html.replace("</body>", f"{seal_html}</body>")
            else:
                contenido_html += seal_html

        # Compilar usando WeasyPrint con URL fetcher anti-SSRF
        html = HTML(string=contenido_html, url_fetcher=safe_weasyprint_url_fetcher)
        css = CSS(string=CSS_ESTILOS, url_fetcher=safe_weasyprint_url_fetcher)

        pdf_bytes = html.write_pdf(stylesheets=[css])
        logger.info("Compilación WeasyPrint completada con éxito.")
        return pdf_bytes

    except Exception as e:
        logger.error(f"Error en compilar_html_a_pdf: {str(e)}")
        raise e
