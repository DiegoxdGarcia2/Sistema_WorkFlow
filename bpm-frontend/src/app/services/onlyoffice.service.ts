import { Injectable, inject } from '@angular/core';
import { HttpClient, HttpParams } from '@angular/common/http';
import { Observable } from 'rxjs';
import { environment } from '../../environments/environment';

export interface PermisoDocumentoDTO {
  sujetoId: string;
  tipoSujeto: 'USER' | 'ROLE' | 'DEPARTMENT';
  nivel: 'READ' | 'WRITE' | 'ADMIN';
}

export interface PermisosDocumentoResponse {
  documentoId: string;
  nombreOriginal: string;
  clasificacion: 'GENERAL' | 'CONFIDENCIAL' | 'CONTRATO' | string;
  permisos: PermisoDocumentoDTO[];
  effectiveLevel: 'ADMIN' | 'WRITE' | 'READ' | 'NONE' | string;
}

export interface OnlyOfficeConfigResponse {
  enabled: boolean;
  serverUrl: string;
  config: any;
  documentoId: string;
  tramiteId?: string;
  nombreOriginal: string;
  versionActual: number;
  readOnly: boolean;
  clasificacion: string;
  effectiveLevel: string;
}

export type TipoPlantillaOffice = 'word' | 'excel' | 'powerpoint';
export type CategoriaPreview = 'PDF' | 'IMAGE' | 'VIDEO' | 'OFFICE' | 'OTHER';

@Injectable({ providedIn: 'root' })
export class OnlyOfficeService {
  private readonly http = inject(HttpClient);
  private readonly baseUrl = `${environment.apiUrl}/onlyoffice`;
  private readonly docsUrl = `${environment.apiUrl}/documentos`;
  private docsApiScriptPromise: Promise<void> | null = null;

  getStatus(): Observable<{
    enabled: boolean;
    reachable?: boolean;
    available?: boolean;
    onlyofficeAvailable?: boolean;
    fallbackToTiptap?: boolean;
    serverUrl: string;
    reason?: string;
  }> {
    return this.http.get<any>(`${this.baseUrl}/status`);
  }

  openBorradorOffice(tramiteId: string): Observable<any> {
    return this.http.post<any>(`${this.baseUrl}/tramite/${tramiteId}/borrador-office`, {});
  }

  compilarPdfDesdeOffice(tramiteId: string): Observable<any> {
    return this.http.post<any>(`${this.baseUrl}/tramite/${tramiteId}/compilar-pdf`, {});
  }

  openNotaOffice(documentoId: string): Observable<any> {
    return this.http.post<any>(`${this.baseUrl}/documento/${documentoId}/nota-office`, {});
  }

  getDownloadTicket(target: string, mode: 'preview' | 'download' = 'preview'): Observable<{ url: string; dlToken: string; expiresInSeconds: number }> {
    return this.http.get<{ url: string; dlToken: string; expiresInSeconds: number }>(
      `${environment.apiUrl}/archivos/download-ticket`,
      { params: { target, mode } }
    );
  }

  getEditorConfig(documentoId: string): Observable<OnlyOfficeConfigResponse> {
    return this.http.get<OnlyOfficeConfigResponse>(`${this.baseUrl}/config/${documentoId}`);
  }

  createBlank(
    tipo: TipoPlantillaOffice,
    nombre: string,
    tramiteId?: string,
    clasificacion = 'GENERAL'
  ): Observable<any> {
    let params = new HttpParams().set('tipo', tipo).set('clasificacion', clasificacion);
    if (nombre && nombre.trim()) {
      params = params.set('nombre', nombre.trim());
    }
    if (tramiteId && tramiteId.trim()) {
      params = params.set('tramiteId', tramiteId.trim());
    }
    return this.http.post<any>(`${this.baseUrl}/create-blank`, null, { params });
  }

  getDocumento(documentoId: string): Observable<any> {
    return this.http.get<any>(`${this.docsUrl}/${documentoId}`);
  }

  getPermisos(documentoId: string): Observable<PermisosDocumentoResponse> {
    return this.http.get<PermisosDocumentoResponse>(`${this.docsUrl}/${documentoId}/permisos`);
  }

  updatePermisos(
    documentoId: string,
    clasificacion: string,
    permisos: PermisoDocumentoDTO[]
  ): Observable<any> {
    return this.http.patch<any>(`${this.docsUrl}/${documentoId}/permisos`, {
      clasificacion,
      permisos
    });
  }

  getAuditoria(documentoId: string): Observable<any[]> {
    return this.http.get<any[]>(`${this.docsUrl}/${documentoId}/auditoria`);
  }

  getUsuariosTenant(tenantId: string): Observable<any[]> {
    return this.http.get<any[]>(`${environment.apiUrl}/usuarios/tenant/${tenantId}`);
  }

  getDepartamentosTenant(tenantId: string): Observable<any[]> {
    return this.http.get<any[]>(`${environment.apiUrl}/departamentos/tenant/${tenantId}`);
  }

  fetchPreviewBlob(idOrKey: string): Observable<Blob> {
    const cleanKey = idOrKey.startsWith('/') ? idOrKey : idOrKey;
    return this.http.get(`${environment.apiUrl}/archivos/preview/${cleanKey}`, {
      responseType: 'blob'
    });
  }

  fetchDownloadBlob(idOrKey: string): Observable<Blob> {
    return this.http.get(`${environment.apiUrl}/archivos/download/${idOrKey}`, {
      responseType: 'blob'
    });
  }

  /**
   * Carga bajo demanda el script DocsAPI de ONLYOFFICE para no bloquear el arranque inicial de Angular
   * si el contenedor Document Server aún no está iniciado.
   */
  loadDocsApiScript(serverUrlOverride?: string): Promise<void> {
    if (typeof (window as any).DocsAPI !== 'undefined') {
      return Promise.resolve();
    }
    if (this.docsApiScriptPromise) {
      return this.docsApiScriptPromise;
    }

    const base = (serverUrlOverride !== undefined ? serverUrlOverride : environment.onlyofficeUrl || '').replace(/\/$/, '');
    const src = `${base}/web-apps/apps/api/documents/api.js`;

    this.docsApiScriptPromise = new Promise<void>((resolve, reject) => {
      const existing = document.querySelector(`script[data-onlyoffice-api="true"]`) as HTMLScriptElement | null;
      if (existing) {
        existing.remove();
      }
      const script = document.createElement('script');
      script.src = src;
      script.async = true;
      script.setAttribute('data-onlyoffice-api', 'true');
      script.onload = () => resolve();
      script.onerror = () => {
        this.docsApiScriptPromise = null;
        reject(new Error(`No se pudo cargar ONLYOFFICE Document Server desde ${src}`));
      };
      document.head.appendChild(script);
    });

    return this.docsApiScriptPromise;
  }

  getExtension(filename?: string): string {
    if (!filename) return '';
    const clean = filename.split('?')[0];
    const dot = clean.lastIndexOf('.');
    return dot >= 0 ? clean.substring(dot + 1).toLowerCase() : '';
  }

  isOfficeEditable(filename?: string): boolean {
    const ext = this.getExtension(filename);
    return ['docx', 'doc', 'odt', 'rtf', 'txt', 'xlsx', 'xls', 'ods', 'csv', 'pptx', 'ppt', 'odp'].includes(ext);
  }

  getPreviewCategory(filename?: string): CategoriaPreview {
    const ext = this.getExtension(filename);
    if (ext === 'pdf') return 'PDF';
    if (['png', 'jpg', 'jpeg', 'gif', 'webp', 'svg'].includes(ext)) return 'IMAGE';
    if (['mp4', 'webm', 'mov', 'avi'].includes(ext)) return 'VIDEO';
    if (this.isOfficeEditable(filename)) return 'OFFICE';
    return 'OTHER';
  }

  buildPreviewTarget(file: any): { keyOrId: string; documentoId?: string | null; nombre: string } | null {
    if (!file) return null;
    const rawPath = file.path || file.url || file.id || '';
    const cleaned = String(rawPath).replace(/^.*\/download\//, '').replace(/^.*\/preview\//, '');
    return {
      keyOrId: cleaned || file.documentoId || file.id,
      documentoId: file.documentoId || null,
      nombre: file.nombreOriginal || file.nombre || 'Archivo'
    };
  }
}
