import 'package:file_picker/file_picker.dart';
import 'package:flutter/foundation.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import '../../core/theme/smartflow_theme.dart';
import 'document_viewer_service.dart';
import 'upload_service.dart';

class PrerequisitosScreen extends ConsumerStatefulWidget {
  final String tramiteId;
  final String? tramiteCodigo;

  const PrerequisitosScreen({
    super.key,
    required this.tramiteId,
    this.tramiteCodigo,
  });

  @override
  ConsumerState<PrerequisitosScreen> createState() => _PrerequisitosScreenState();
}

class _PrerequisitosScreenState extends ConsumerState<PrerequisitosScreen> {
  bool _isLoading = true;
  String? _errorMessage;
  List<String> _requisitosIniciales = [];
  String? _pasoActivo;
  List<String> _documentosRequeridosPaso = [];
  List<Map<String, dynamic>> _archivosSubidos = [];

  final Map<String, double> _uploadProgress = {};
  final Map<String, bool> _isUploading = {};
  final Map<String, Map<String, dynamic>> _visionResults = {};
  String? _openingFileKey;
  double? _openingProgress;

  @override
  void initState() {
    super.initState();
    _loadPrerequisitos();
  }

  Future<void> _loadPrerequisitos() async {
    setState(() {
      _isLoading = true;
      _errorMessage = null;
    });

    try {
      final uploadService = ref.read(uploadServiceProvider);
      final data = await uploadService.getPrerequisitos(widget.tramiteId);

      setState(() {
        _requisitosIniciales = List<String>.from(data['requisitosIniciales'] ?? []);
        _pasoActivo = data['pasoActivo']?.toString();
        _documentosRequeridosPaso =
            List<String>.from(data['documentosRequeridosPaso'] ?? []);
        _archivosSubidos =
            List<Map<String, dynamic>>.from(data['archivosSubidos'] ?? []);
        _isLoading = false;
      });
    } catch (e) {
      setState(() {
        _errorMessage = e.toString().replaceAll('Exception: ', '');
        _isLoading = false;
      });
    }
  }

  Map<String, dynamic>? _getUploadedFileInfo(String docName) {
    final nombreDoc = docName.toLowerCase();
    for (final archivo in _archivosSubidos) {
      final nombreArchivo = (archivo['nombre'] ?? '').toString().toLowerCase();
      if (nombreArchivo.contains(nombreDoc) || nombreDoc.contains(nombreArchivo)) {
        return archivo;
      }
    }
    return null;
  }

  bool _isDocumentUploaded(String docName) {
    return _getUploadedFileInfo(docName) != null;
  }

  String _fileKey(Map<String, dynamic> fileInfo) {
    return '${fileInfo['id'] ?? ''}|${fileInfo['nombre'] ?? ''}';
  }

  IconData _iconForFile(String fileName) {
    final lower = fileName.trim().toLowerCase();
    if (lower.endsWith('.pdf')) return Icons.picture_as_pdf_rounded;
    if (isImageFileName(lower)) return Icons.image_outlined;
    if (lower.endsWith('.doc') || lower.endsWith('.docx')) {
      return Icons.description_outlined;
    }
    if (lower.endsWith('.xls') || lower.endsWith('.xlsx')) {
      return Icons.table_chart_outlined;
    }
    return Icons.insert_drive_file_outlined;
  }

  Color _colorForFile(String fileName) {
    final lower = fileName.trim().toLowerCase();
    if (lower.endsWith('.pdf')) return SmartFlowColors.danger;
    if (isImageFileName(lower)) return SmartFlowColors.bluePrimary;
    if (lower.endsWith('.doc') || lower.endsWith('.docx')) {
      return SmartFlowColors.blueDark;
    }
    if (lower.endsWith('.xls') || lower.endsWith('.xlsx')) {
      return SmartFlowColors.success;
    }
    return SmartFlowColors.textSecondary;
  }

  Future<void> _openUploadedFile(Map<String, dynamic> fileInfo) async {
    if (_openingFileKey != null) return;

    final fileKey = _fileKey(fileInfo);
    final fileName = (fileInfo['nombre'] ?? 'documento').toString();
    final mimeType = resolveMimeType(fileName);
    String? downloadUrl;
    try {
      downloadUrl = resolveDocumentDownloadUrl(fileInfo);
    } catch (_) {}

    setState(() {
      _openingFileKey = fileKey;
      _openingProgress = null;
    });

    try {
      final viewer = ref.read(documentViewerServiceProvider);
      final bytes = await viewer.downloadBytes(
        fileInfo: fileInfo,
        onProgress: (p) {
          if (mounted) {
            setState(() => _openingProgress = p);
          }
        },
      );

      if (!mounted) return;
      setState(() {
        _openingFileKey = null;
        _openingProgress = null;
      });

      if (isImageFileName(fileName)) {
        await showImagePreviewModal(
          context,
          bytes: bytes,
          fileName: fileName,
          onOpenExternal: kIsWeb
              ? null
              : () async {
                  final ok = await viewer.openFileOnAndroid(
                    bytes: bytes,
                    fileName: fileName,
                    mimeType: mimeType,
                    fallbackUrl: downloadUrl,
                  );
                  if (!ok && mounted) {
                    ScaffoldMessenger.of(context).showSnackBar(
                      SnackBar(
                        content: Text('No se encontró otra app para abrir "$fileName".'),
                        backgroundColor: SmartFlowColors.warning,
                        behavior: SnackBarBehavior.floating,
                      ),
                    );
                  }
                },
        );
      } else if (!kIsWeb) {
        var opened = await viewer.openFileOnAndroid(
          bytes: bytes,
          fileName: fileName,
          mimeType: mimeType,
          fallbackUrl: downloadUrl,
        );
        if (!opened) {
          final signedUrl = await viewer.resolveSignedDownloadUrl(
            fileInfo,
            mode: 'preview',
          );
          if (signedUrl.isNotEmpty) {
            opened = await viewer.openUrlOnAndroid(signedUrl);
          }
        }
        if (!opened && mounted) {
          ScaffoldMessenger.of(context).showSnackBar(
            SnackBar(
              content: Text(
                'No se encontró un visor instalado en el teléfono para "$fileName" ($mimeType).',
              ),
              backgroundColor: SmartFlowColors.warning,
              behavior: SnackBarBehavior.floating,
            ),
          );
        }
      } else {
        ScaffoldMessenger.of(context).showSnackBar(
          SnackBar(
            content: Text(
              'Archivo "$fileName" descargado (${(bytes.length / 1024).toStringAsFixed(1)} KB). La apertura nativa directa está optimizada para Android.',
            ),
            backgroundColor: SmartFlowColors.blueDark,
            behavior: SnackBarBehavior.floating,
          ),
        );
      }
    } catch (e) {
      if (mounted) {
        ScaffoldMessenger.of(context).showSnackBar(
          SnackBar(
            content: Text(
              'No se pudo abrir "$fileName": ${e.toString().replaceAll('Exception: ', '')}',
            ),
            backgroundColor: SmartFlowColors.danger,
            behavior: SnackBarBehavior.floating,
          ),
        );
      }
    } finally {
      if (mounted) {
        setState(() {
          _openingFileKey = null;
          _openingProgress = null;
        });
      }
    }
  }

  Future<void> _pickAndUploadFile(String docName) async {
    try {
      final result = await FilePicker.platform.pickFiles(
        type: FileType.custom,
        allowedExtensions: ['pdf', 'jpg', 'jpeg', 'png', 'docx', 'xlsx'],
        withData: kIsWeb,
      );

      if (result == null) return;

      final picked = result.files.single;
      if (kIsWeb ? picked.bytes == null : picked.path == null) return;

      if (picked.size > 20 * 1024 * 1024) {
        if (mounted) {
          ScaffoldMessenger.of(context).showSnackBar(
            const SnackBar(
              content: Text('El archivo excede el tamaño máximo de 20 MB.'),
              backgroundColor: SmartFlowColors.danger,
              behavior: SnackBarBehavior.floating,
            ),
          );
        }
        return;
      }

      setState(() {
        _isUploading[docName] = true;
        _uploadProgress[docName] = 0.0;
      });

      final uploadService = ref.read(uploadServiceProvider);
      await uploadService.uploadCliente(
        tramiteId: widget.tramiteId,
        fileName: picked.name,
        bytes: picked.bytes,
        filePath: kIsWeb ? null : picked.path,
        onProgress: (sent, total) {
          if (total > 0 && mounted) {
            setState(() => _uploadProgress[docName] = sent / total);
          }
        },
      );

      final visionRes = await uploadService.verifyDocumentWithVisionAi(
        fileName: picked.name,
        bytes: picked.bytes,
        filePath: kIsWeb ? null : picked.path,
        requisitoEsperado: docName,
      );

      if (mounted) {
        if (visionRes != null) {
          setState(() => _visionResults[docName] = visionRes);
        }
        final visionText = visionRes != null
            ? ' · Visión IA: ${visionRes['scoreValidez'] ?? 0}% (${visionRes['diagnostico'] ?? 'Validado'})'
            : '';
        final isValid = visionRes == null || (visionRes['valido'] == true);
        ScaffoldMessenger.of(context).showSnackBar(
          SnackBar(
            content: Text('Documento "${picked.name}" subido a AWS S3$visionText'),
            backgroundColor:
                isValid ? SmartFlowColors.success : SmartFlowColors.warning,
            behavior: SnackBarBehavior.floating,
            duration: const Duration(seconds: 4),
          ),
        );
      }

      await _loadPrerequisitos();
    } catch (e) {
      if (mounted) {
        ScaffoldMessenger.of(context).showSnackBar(
          SnackBar(
            content: Text(
              'Error al subir archivo: ${e.toString().replaceAll('Exception: ', '')}',
            ),
            backgroundColor: SmartFlowColors.danger,
            behavior: SnackBarBehavior.floating,
          ),
        );
      }
    } finally {
      if (mounted) {
        setState(() {
          _isUploading[docName] = false;
          _uploadProgress.remove(docName);
        });
      }
    }
  }

  Widget _buildVisionBadge(String key) {
    final res = _visionResults[key];
    if (res == null) return const SizedBox.shrink();
    final isValid = res['valido'] == true;
    final score = res['scoreValidez'] ?? 0;
    final diag = (res['diagnostico'] ?? 'Validado').toString();
    final color = isValid ? SmartFlowColors.success : SmartFlowColors.warning;
    final bg = isValid ? SmartFlowColors.successSoft : SmartFlowColors.warningSoft;

    return Container(
      margin: const EdgeInsets.only(top: 8),
      padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 6),
      decoration: BoxDecoration(
        color: bg,
        borderRadius: BorderRadius.circular(10),
        border: Border.all(color: color.withValues(alpha: 0.3)),
      ),
      child: Row(
        children: [
          Icon(Icons.auto_awesome_rounded, size: 15, color: color),
          const SizedBox(width: 6),
          Expanded(
            child: Text(
              'Visión IA: $score% — $diag',
              style: TextStyle(
                fontSize: 12,
                fontWeight: FontWeight.w700,
                color: color,
              ),
            ),
          ),
        ],
      ),
    );
  }

  @override
  Widget build(BuildContext context) {
    final allRequired = <String>{
      ..._requisitosIniciales,
      ..._documentosRequeridosPaso,
    };

    final pendingDocs = allRequired.where((d) => !_isDocumentUploaded(d)).toList();
    final completedDocs = allRequired.where(_isDocumentUploaded).toList();
    final matchedKeys = completedDocs
        .map(_getUploadedFileInfo)
        .whereType<Map<String, dynamic>>()
        .map(_fileKey)
        .toSet();
    final extraUploadedFiles = _archivosSubidos
        .where((f) => !matchedKeys.contains(_fileKey(f)))
        .toList();
    final extraUploading = _isUploading['Documento_Adicional'] ?? false;
    final extraProgress = _uploadProgress['Documento_Adicional'] ?? 0.0;
    final totalReq = allRequired.length;
    final pct = totalReq == 0 ? 1.0 : (completedDocs.length / totalReq).clamp(0.0, 1.0);

    return Scaffold(
      backgroundColor: SmartFlowColors.surface,
      appBar: AppBar(
        backgroundColor: SmartFlowColors.navy,
        title: const Text('Documentos y Requisitos (S3)'),
        actions: [
          IconButton(
            icon: const Icon(Icons.refresh_rounded, color: Colors.white),
            onPressed: _loadPrerequisitos,
          ),
        ],
      ),
      body: Center(
        child: ConstrainedBox(
          constraints: const BoxConstraints(maxWidth: 720),
          child: _isLoading
              ? const Center(
                  child: Column(
                    mainAxisAlignment: MainAxisAlignment.center,
                    children: [
                      CircularProgressIndicator(),
                      SizedBox(height: 14),
                      Text('Cargando requisitos del trámite...'),
                    ],
                  ),
                )
              : _errorMessage != null
                  ? Center(
                      child: Padding(
                        padding: const EdgeInsets.all(24),
                        child: Column(
                          mainAxisAlignment: MainAxisAlignment.center,
                          children: [
                            const Icon(
                              Icons.error_outline_rounded,
                              size: 58,
                              color: SmartFlowColors.danger,
                            ),
                            const SizedBox(height: 14),
                            Text(
                              'Error al cargar requisitos',
                              style: Theme.of(context).textTheme.titleLarge,
                            ),
                            const SizedBox(height: 8),
                            Text(_errorMessage!, textAlign: TextAlign.center),
                            const SizedBox(height: 20),
                            ElevatedButton.icon(
                              onPressed: _loadPrerequisitos,
                              icon: const Icon(Icons.refresh_rounded),
                              label: const Text('Reintentar'),
                            ),
                          ],
                        ),
                      ),
                    )
                  : CustomScrollView(
                      slivers: [
                        SliverToBoxAdapter(
                          child: Container(
                            padding: const EdgeInsets.all(18),
                            margin: const EdgeInsets.all(16),
                            decoration: BoxDecoration(
                              color: Colors.white,
                              borderRadius: BorderRadius.circular(18),
                              border: Border.all(color: SmartFlowColors.border),
                            ),
                            child: Column(
                              crossAxisAlignment: CrossAxisAlignment.start,
                              children: [
                                Row(
                                  children: [
                                    const Icon(
                                      Icons.cloud_done_outlined,
                                      color: SmartFlowColors.bluePrimary,
                                    ),
                                    const SizedBox(width: 8),
                                    Expanded(
                                      child: Text(
                                        widget.tramiteCodigo != null
                                            ? 'Trámite #${widget.tramiteCodigo}'
                                            : 'Expediente AWS S3',
                                        style: Theme.of(context).textTheme.titleMedium,
                                      ),
                                    ),
                                  ],
                                ),
                                const Divider(height: 20),
                                if (_pasoActivo != null && _pasoActivo!.isNotEmpty) ...[
                                  Row(
                                    children: [
                                      const Text(
                                        'Paso activo: ',
                                        style: TextStyle(
                                          color: SmartFlowColors.textSecondary,
                                          fontSize: 13.5,
                                        ),
                                      ),
                                      Expanded(
                                        child: Text(
                                          _pasoActivo!,
                                          style: const TextStyle(
                                            fontWeight: FontWeight.w700,
                                            color: SmartFlowColors.blueDark,
                                            fontSize: 13.5,
                                          ),
                                        ),
                                      ),
                                    ],
                                  ),
                                  const SizedBox(height: 10),
                                ],
                                Row(
                                  mainAxisAlignment: MainAxisAlignment.spaceBetween,
                                  children: [
                                    const Text(
                                      'Documentos adjuntos en AWS S3',
                                      style: TextStyle(
                                        fontSize: 13,
                                        fontWeight: FontWeight.w600,
                                        color: SmartFlowColors.textSecondary,
                                      ),
                                    ),
                                    Text(
                                      totalReq > 0
                                          ? '${completedDocs.length}/$totalReq requisitos'
                                          : '${_archivosSubidos.length} archivos',
                                      style: TextStyle(
                                        fontSize: 13,
                                        fontWeight: FontWeight.w700,
                                        color: pendingDocs.isEmpty
                                            ? SmartFlowColors.success
                                            : SmartFlowColors.orangeAccent,
                                      ),
                                    ),
                                  ],
                                ),
                                if (totalReq > 0) ...[
                                  const SizedBox(height: 8),
                                  ClipRRect(
                                    borderRadius: BorderRadius.circular(6),
                                    child: LinearProgressIndicator(
                                      value: pct,
                                      minHeight: 8,
                                      backgroundColor: SmartFlowColors.surfaceAlt,
                                      color: pendingDocs.isEmpty
                                          ? SmartFlowColors.success
                                          : SmartFlowColors.bluePrimary,
                                    ),
                                  ),
                                ],
                              ],
                            ),
                          ),
                        ),
                        if (pendingDocs.isNotEmpty) ...[
                          SliverToBoxAdapter(
                            child: Padding(
                              padding: const EdgeInsets.symmetric(
                                horizontal: 18,
                                vertical: 6,
                              ),
                              child: Text(
                                'REQUISITOS PENDIENTES (${pendingDocs.length})',
                                style: const TextStyle(
                                  fontSize: 12,
                                  fontWeight: FontWeight.w700,
                                  color: SmartFlowColors.textSecondary,
                                  letterSpacing: 1.1,
                                ),
                              ),
                            ),
                          ),
                          SliverPadding(
                            padding: const EdgeInsets.symmetric(horizontal: 16),
                            sliver: SliverList(
                              delegate: SliverChildBuilderDelegate(
                                (context, index) {
                                  final docName = pendingDocs[index];
                                  final isUploading = _isUploading[docName] ?? false;
                                  final progress = _uploadProgress[docName] ?? 0.0;

                                  return Card(
                                    margin: const EdgeInsets.only(bottom: 12),
                                    child: Padding(
                                      padding: const EdgeInsets.all(16),
                                      child: Column(
                                        crossAxisAlignment: CrossAxisAlignment.start,
                                        children: [
                                          Row(
                                            children: [
                                              Container(
                                                padding: const EdgeInsets.all(9),
                                                decoration: BoxDecoration(
                                                  color: SmartFlowColors.blueSoft,
                                                  borderRadius: BorderRadius.circular(10),
                                                ),
                                                child: const Icon(
                                                  Icons.cloud_upload_outlined,
                                                  color: SmartFlowColors.bluePrimary,
                                                ),
                                              ),
                                              const SizedBox(width: 12),
                                              Expanded(
                                                child: Column(
                                                  crossAxisAlignment:
                                                      CrossAxisAlignment.start,
                                                  children: [
                                                    Text(
                                                      docName,
                                                      style: const TextStyle(
                                                        fontWeight: FontWeight.w700,
                                                        fontSize: 15,
                                                      ),
                                                    ),
                                                    const SizedBox(height: 3),
                                                    const Text(
                                                      'PDF, JPG, PNG, DOCX, XLSX · Máx 20 MB · Validación Visión IA',
                                                      style: TextStyle(
                                                        fontSize: 11.5,
                                                        color: SmartFlowColors.textMuted,
                                                      ),
                                                    ),
                                                  ],
                                                ),
                                              ),
                                            ],
                                          ),
                                          _buildVisionBadge(docName),
                                          if (isUploading) ...[
                                            const SizedBox(height: 12),
                                            Row(
                                              children: [
                                                Expanded(
                                                  child: LinearProgressIndicator(
                                                    value: progress,
                                                    backgroundColor:
                                                        SmartFlowColors.surfaceAlt,
                                                    color: SmartFlowColors.bluePrimary,
                                                    minHeight: 7,
                                                    borderRadius: BorderRadius.circular(4),
                                                  ),
                                                ),
                                                const SizedBox(width: 12),
                                                Text(
                                                  '${(progress * 100).toStringAsFixed(0)}%',
                                                  style: const TextStyle(
                                                    fontSize: 12,
                                                    fontWeight: FontWeight.w700,
                                                    color: SmartFlowColors.bluePrimary,
                                                  ),
                                                ),
                                              ],
                                            ),
                                          ] else ...[
                                            const SizedBox(height: 12),
                                            Align(
                                              alignment: Alignment.centerRight,
                                              child: ElevatedButton.icon(
                                                style: ElevatedButton.styleFrom(
                                                  backgroundColor:
                                                      SmartFlowColors.bluePrimary,
                                                  foregroundColor: Colors.white,
                                                  padding: const EdgeInsets.symmetric(
                                                    horizontal: 14,
                                                    vertical: 10,
                                                  ),
                                                ),
                                                onPressed: () =>
                                                    _pickAndUploadFile(docName),
                                                icon: const Icon(
                                                  Icons.file_upload_outlined,
                                                  size: 18,
                                                ),
                                                label: const Text('Subir a S3'),
                                              ),
                                            ),
                                          ],
                                        ],
                                      ),
                                    ),
                                  );
                                },
                                childCount: pendingDocs.length,
                              ),
                            ),
                          ),
                        ],
                        if (completedDocs.isNotEmpty) ...[
                          SliverToBoxAdapter(
                            child: Padding(
                              padding: const EdgeInsets.symmetric(
                                horizontal: 18,
                                vertical: 10,
                              ),
                              child: Text(
                                'REQUISITOS ENTREGADOS (${completedDocs.length})',
                                style: const TextStyle(
                                  fontSize: 12,
                                  fontWeight: FontWeight.w700,
                                  color: SmartFlowColors.textSecondary,
                                  letterSpacing: 1.1,
                                ),
                              ),
                            ),
                          ),
                          SliverPadding(
                            padding: const EdgeInsets.symmetric(horizontal: 16),
                            sliver: SliverList(
                              delegate: SliverChildBuilderDelegate(
                                (context, index) {
                                  final docName = completedDocs[index];
                                  final matchedFile = _getUploadedFileInfo(docName);
                                  final actualName =
                                      (matchedFile?['nombre'] ?? docName).toString();
                                  final isOpeningThis = matchedFile != null &&
                                      _openingFileKey == _fileKey(matchedFile);
                                  return Card(
                                    color: SmartFlowColors.successSoft,
                                    margin: const EdgeInsets.only(bottom: 10),
                                    child: Padding(
                                      padding: const EdgeInsets.all(14),
                                      child: Column(
                                        crossAxisAlignment: CrossAxisAlignment.start,
                                        children: [
                                          ListTile(
                                            contentPadding: EdgeInsets.zero,
                                            onTap: matchedFile != null
                                                ? () => _openUploadedFile(matchedFile)
                                                : null,
                                            leading: const Icon(
                                              Icons.check_circle_rounded,
                                              color: SmartFlowColors.success,
                                              size: 28,
                                            ),
                                            title: Text(
                                              docName,
                                              style: const TextStyle(
                                                fontWeight: FontWeight.w700,
                                                fontSize: 14.5,
                                              ),
                                            ),
                                            subtitle: Text(
                                              matchedFile != null
                                                  ? '$actualName · Toca para abrir'
                                                  : actualName,
                                              maxLines: 1,
                                              overflow: TextOverflow.ellipsis,
                                            ),
                                            trailing: matchedFile == null
                                                ? null
                                                : (isOpeningThis
                                                    ? SizedBox(
                                                        width: 24,
                                                        height: 24,
                                                        child: CircularProgressIndicator(
                                                          value: _openingProgress,
                                                          strokeWidth: 2.5,
                                                        ),
                                                      )
                                                    : TextButton.icon(
                                                        onPressed: () =>
                                                            _openUploadedFile(matchedFile),
                                                        icon: const Icon(
                                                          Icons.open_in_new_rounded,
                                                          size: 16,
                                                        ),
                                                        label: const Text('Abrir'),
                                                      )),
                                          ),
                                          _buildVisionBadge(docName),
                                        ],
                                      ),
                                    ),
                                  );
                                },
                                childCount: completedDocs.length,
                              ),
                            ),
                          ),
                        ],
                        if (extraUploadedFiles.isNotEmpty) ...[
                          SliverToBoxAdapter(
                            child: Padding(
                              padding: const EdgeInsets.symmetric(
                                horizontal: 18,
                                vertical: 8,
                              ),
                              child: Text(
                                allRequired.isEmpty
                                    ? 'ARCHIVOS CARGADOS EN S3 (${extraUploadedFiles.length})'
                                    : 'OTROS ARCHIVOS DEL EXPEDIENTE EN S3 (${extraUploadedFiles.length})',
                                style: const TextStyle(
                                  fontSize: 12,
                                  fontWeight: FontWeight.w700,
                                  color: SmartFlowColors.textSecondary,
                                  letterSpacing: 1.1,
                                ),
                              ),
                            ),
                          ),
                          SliverPadding(
                            padding: const EdgeInsets.symmetric(horizontal: 16),
                            sliver: SliverList(
                              delegate: SliverChildBuilderDelegate(
                                (context, index) {
                                  final f = extraUploadedFiles[index];
                                  final fName = (f['nombre'] ?? 'Archivo S3').toString();
                                  final isOpeningThis = _openingFileKey == _fileKey(f);
                                  return Card(
                                    margin: const EdgeInsets.only(bottom: 8),
                                    child: ListTile(
                                      onTap: () => _openUploadedFile(f),
                                      leading: Icon(
                                        _iconForFile(fName),
                                        color: _colorForFile(fName),
                                      ),
                                      title: Text(
                                        fName,
                                        style: const TextStyle(fontWeight: FontWeight.w600),
                                      ),
                                      subtitle: const Text(
                                        'Almacenado en AWS S3 · Toca para abrir',
                                      ),
                                      trailing: isOpeningThis
                                          ? SizedBox(
                                              width: 24,
                                              height: 24,
                                              child: CircularProgressIndicator(
                                                value: _openingProgress,
                                                strokeWidth: 2.5,
                                              ),
                                            )
                                          : const Icon(
                                              Icons.open_in_new_rounded,
                                              color: SmartFlowColors.bluePrimary,
                                              size: 20,
                                            ),
                                    ),
                                  );
                                },
                                childCount: extraUploadedFiles.length,
                              ),
                            ),
                          ),
                        ],
                        SliverToBoxAdapter(
                          child: Padding(
                            padding: const EdgeInsets.all(16),
                            child: Card(
                              child: Padding(
                                padding: const EdgeInsets.all(16),
                                child: Column(
                                  crossAxisAlignment: CrossAxisAlignment.stretch,
                                  children: [
                                    Text(
                                      allRequired.isEmpty
                                          ? 'Este trámite no tiene requisitos predefinidos obligatorios'
                                          : '¿Necesitas adjuntar un respaldo adicional?',
                                      style: Theme.of(context).textTheme.titleMedium,
                                    ),
                                    const SizedBox(height: 4),
                                    Text(
                                      'Sube cualquier comprobante o anexo directamente a la carpeta organizada en AWS S3.',
                                      style: Theme.of(context).textTheme.bodyMedium,
                                    ),
                                    _buildVisionBadge('Documento_Adicional'),
                                    const SizedBox(height: 12),
                                    if (extraUploading)
                                      LinearProgressIndicator(
                                        value: extraProgress,
                                        minHeight: 7,
                                        borderRadius: BorderRadius.circular(4),
                                      )
                                    else
                                      ElevatedButton.icon(
                                        style: ElevatedButton.styleFrom(
                                          backgroundColor: SmartFlowColors.orangeAccent,
                                          foregroundColor: Colors.white,
                                        ),
                                        onPressed: () =>
                                            _pickAndUploadFile('Documento_Adicional'),
                                        icon: const Icon(Icons.attach_file_rounded),
                                        label: const Text(
                                          'Adjuntar Documento Adicional (AWS S3)',
                                        ),
                                      ),
                                  ],
                                ),
                              ),
                            ),
                          ),
                        ),
                        SliverToBoxAdapter(
                          child: Padding(
                            padding: const EdgeInsets.fromLTRB(16, 4, 16, 24),
                            child: OutlinedButton(
                              onPressed: () => Navigator.pop(context),
                              child: Text(
                                pendingDocs.isEmpty
                                    ? 'Volver al Seguimiento'
                                    : 'Volver',
                              ),
                            ),
                          ),
                        ),
                      ],
                    ),
        ),
      ),
    );
  }
}
