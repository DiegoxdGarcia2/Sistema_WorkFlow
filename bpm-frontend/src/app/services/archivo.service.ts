import { Injectable } from '@angular/core';
import { HttpClient } from '@angular/common/http';
import { Observable } from 'rxjs';

import { environment } from '../../environments/environment';

@Injectable({ providedIn: 'root' })
export class ArchivoService {
  private readonly baseUrl = `${environment.apiUrl}/archivos`;

  constructor(private http: HttpClient) {}

  subir(file: File, tramiteId?: string): Observable<any> {
    const formData = new FormData();
    formData.append('file', file);
    if (tramiteId) {
      formData.append('tramiteId', tramiteId);
    }
    return this.http.post(`${this.baseUrl}/upload`, formData);
  }

  subirDocumentoGeneral(file: File, tramiteId?: string, clasificacion = 'GENERAL'): Observable<any> {
    const formData = new FormData();
    formData.append('file', file);
    if (tramiteId) {
      formData.append('tramiteId', tramiteId);
    }
    formData.append('clasificacion', clasificacion);
    return this.http.post(`${environment.apiUrl}/documentos/upload-general`, formData);
  }

  subirNuevaVersion(tramiteId: string, documentoId: string, file: File): Observable<any> {
    const formData = new FormData();
    formData.append('file', file);
    return this.http.put(`${environment.apiUrl}/tramites/${tramiteId}/documentos/${documentoId}`, formData);
  }

  getDownloadUrl(id: string, cloudUrl?: string): string {
    if (cloudUrl) return cloudUrl;
    return `${this.baseUrl}/download/${id}`;
  }

  getPreviewUrl(idOrKey: string): string {
    return `${this.baseUrl}/preview/${idOrKey}`;
  }

  getDownloadTicket(target: string, mode: 'preview' | 'download' = 'preview'): Observable<{ url: string; dlToken: string; expiresInSeconds: number }> {
    return this.http.get<{ url: string; dlToken: string; expiresInSeconds: number }>(
      `${this.baseUrl}/download-ticket`,
      { params: { target, mode } }
    );
  }
}
