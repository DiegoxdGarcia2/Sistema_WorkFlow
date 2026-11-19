import 'package:dio/dio.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:hive_flutter/hive_flutter.dart';
import '../../core/models/tramite_model.dart';
import '../../core/network/network_provider.dart';
import '../../core/theme/smartflow_theme.dart';
import '../sync/sync_worker.dart';

/// Modal para crear un trámite en línea o encolarlo en Hive en modo Offline-First.
class NewTramiteSheet extends ConsumerStatefulWidget {
  const NewTramiteSheet({super.key});

  @override
  ConsumerState<NewTramiteSheet> createState() => _NewTramiteSheetState();
}

class _NewTramiteSheetState extends ConsumerState<NewTramiteSheet> {
  final TextEditingController _docRefController = TextEditingController();

  bool _loadingPolicies = true;
  bool _submitting = false;
  bool _saveOffline = false;
  List<Map<String, dynamic>> _politicas = [];
  String? _selectedPoliticaId;

  @override
  void initState() {
    super.initState();
    _loadPoliticas();
  }

  @override
  void dispose() {
    _docRefController.dispose();
    super.dispose();
  }

  Future<void> _loadPoliticas() async {
    final profile = ref.read(userProfileProvider);
    final tenantId = profile?.tenantId ?? '';
    final list = await ref.read(syncWorkerProvider).fetchAndCachePoliticas(tenantId);
    if (!mounted) return;
    setState(() {
      _politicas = list;
      _selectedPoliticaId = list.isNotEmpty ? list.first['id']?.toString() : null;
      _loadingPolicies = false;
    });
  }

  Future<void> _guardarEnHiveOffline(Map<String, dynamic> politica) async {
    final profile = ref.read(userProfileProvider);
    final clienteId = ref.read(clientIdProvider) ?? profile?.clienteId ?? '';
    final userId = profile?.id.isNotEmpty == true ? profile!.id : clienteId;
    final offlineId = 'off-${DateTime.now().millisecondsSinceEpoch}';

    final model = TramiteModel(
      politicaId: (politica['id'] ?? '').toString(),
      tenantId: profile?.tenantId ?? '',
      clienteId: clienteId,
      documentoCliente: _docRefController.text.trim().isNotEmpty
          ? _docRefController.text.trim()
          : clienteId,
      clienteNombre: profile?.fullName ?? 'Cliente SmartFlow',
      estado: 'INICIADO',
      iniciadoEn: DateTime.now(),
      syncStatus: 'PENDING',
      offlineId: offlineId,
      usuarioId: userId,
    );

    final box = Hive.box<TramiteModel>('tramites_box');
    await box.add(model);
  }

  Future<void> _submit() async {
    if (_selectedPoliticaId == null) return;
    final politica = _politicas.firstWhere(
      (p) => p['id']?.toString() == _selectedPoliticaId,
      orElse: () => _politicas.first,
    );

    setState(() => _submitting = true);

    if (_saveOffline) {
      await _guardarEnHiveOffline(politica);
      if (mounted) {
        Navigator.pop(context, 'OFFLINE');
      }
      return;
    }

    final profile = ref.read(userProfileProvider);
    final clienteId = ref.read(clientIdProvider) ?? profile?.clienteId ?? '';
    final userId = profile?.id.isNotEmpty == true ? profile!.id : clienteId;

    try {
      final dio = ref.read(dioProvider);
      final resp = await dio.post(
        '/tramites',
        data: {
          'politicaId': politica['id'],
          'usuarioId': userId,
          'clienteId': clienteId,
          'documentoCliente': _docRefController.text.trim().isNotEmpty
              ? _docRefController.text.trim()
              : clienteId,
          'clienteNombre': profile?.fullName ?? 'Cliente SmartFlow',
        },
      );

      if (resp.statusCode == 200 || resp.statusCode == 201) {
        await ref.read(syncWorkerProvider).pullTramites();
        if (mounted) {
          Navigator.pop(context, 'ONLINE');
        }
        return;
      }
    } on DioException catch (e) {
      final status = e.response?.statusCode;
      final isClientRuleError = status != null && status >= 400 && status < 500;
      if (isClientRuleError) {
        if (mounted) {
          final msg = e.response?.data is Map
              ? (e.response?.data['message']?.toString() ?? 'Solicitud rechazada.')
              : 'No se pudo iniciar el trámite.';
          setState(() => _submitting = false);
          ScaffoldMessenger.of(context).showSnackBar(
            SnackBar(
              content: Text(msg),
              backgroundColor: SmartFlowColors.danger,
              behavior: SnackBarBehavior.floating,
            ),
          );
        }
        return;
      }

      // Falla de red/servidor -> guardar automáticamente en Hive para sincronización posterior
      await _guardarEnHiveOffline(politica);
      if (mounted) {
        Navigator.pop(context, 'OFFLINE_FALLBACK');
      }
      return;
    } finally {
      if (mounted) {
        setState(() => _submitting = false);
      }
    }
  }

  @override
  Widget build(BuildContext context) {
    final selectedMap = _politicas.isEmpty
        ? null
        : _politicas.firstWhere(
            (p) => p['id']?.toString() == _selectedPoliticaId,
            orElse: () => _politicas.first,
          );
    final reqs = selectedMap != null
        ? List<String>.from(selectedMap['requisitosIniciales'] ?? const [])
        : <String>[];

    return Container(
      decoration: const BoxDecoration(
        color: Colors.white,
        borderRadius: BorderRadius.vertical(top: Radius.circular(24)),
      ),
      child: SafeArea(
        child: SingleChildScrollView(
          padding: EdgeInsets.only(
            top: 16,
            left: 20,
            right: 20,
            bottom: MediaQuery.of(context).viewInsets.bottom + 20,
          ),
          child: Center(
            child: ConstrainedBox(
              constraints: const BoxConstraints(maxWidth: 560),
              child: Column(
                mainAxisSize: MainAxisSize.min,
                crossAxisAlignment: CrossAxisAlignment.stretch,
                children: [
                  Center(
                    child: Container(
                      width: 44,
                      height: 4,
                      decoration: BoxDecoration(
                        color: SmartFlowColors.border,
                        borderRadius: BorderRadius.circular(2),
                      ),
                    ),
                  ),
                  const SizedBox(height: 16),
                  Row(
                    children: [
                      Container(
                        padding: const EdgeInsets.all(10),
                        decoration: BoxDecoration(
                          color: SmartFlowColors.blueSoft,
                          borderRadius: BorderRadius.circular(12),
                        ),
                        child: const Icon(
                          Icons.add_task_rounded,
                          color: SmartFlowColors.bluePrimary,
                        ),
                      ),
                      const SizedBox(width: 12),
                      Expanded(
                        child: Column(
                          crossAxisAlignment: CrossAxisAlignment.start,
                          children: [
                            Text(
                              'Nueva Solicitud de Trámite',
                              style: Theme.of(context).textTheme.titleLarge,
                            ),
                            Text(
                              'Envía directo a Cloud Run o guarda en cola Hive sin Internet.',
                              style: Theme.of(context).textTheme.bodySmall,
                            ),
                          ],
                        ),
                      ),
                    ],
                  ),
                  const SizedBox(height: 18),
                  if (_loadingPolicies)
                    const Padding(
                      padding: EdgeInsets.symmetric(vertical: 28),
                      child: Center(child: CircularProgressIndicator()),
                    )
                  else ...[
                    DropdownButtonFormField<String>(
                      initialValue: _selectedPoliticaId,
                      isExpanded: true,
                      decoration: const InputDecoration(
                        labelText: 'Tipo de Trámite / Política Activa',
                        prefixIcon: Icon(Icons.account_tree_outlined),
                      ),
                      items: _politicas.map((p) {
                        return DropdownMenuItem<String>(
                          value: p['id']?.toString(),
                          child: Text(
                            p['nombre']?.toString() ?? 'Política',
                            overflow: TextOverflow.ellipsis,
                          ),
                        );
                      }).toList(),
                      onChanged: (val) => setState(() => _selectedPoliticaId = val),
                    ),
                    if (selectedMap != null &&
                        (selectedMap['descripcion']?.toString().isNotEmpty ?? false)) ...[
                      const SizedBox(height: 10),
                      Container(
                        padding: const EdgeInsets.all(12),
                        decoration: BoxDecoration(
                          color: SmartFlowColors.surface,
                          borderRadius: BorderRadius.circular(12),
                          border: Border.all(color: SmartFlowColors.border),
                        ),
                        child: Text(
                          selectedMap['descripcion'].toString(),
                          style: Theme.of(context).textTheme.bodyMedium,
                        ),
                      ),
                    ],
                    if (reqs.isNotEmpty) ...[
                      const SizedBox(height: 10),
                      Wrap(
                        spacing: 6,
                        runSpacing: 6,
                        children: reqs
                            .map(
                              (r) => Chip(
                                avatar: const Icon(Icons.attach_file, size: 14),
                                label: Text(r, style: const TextStyle(fontSize: 12)),
                                backgroundColor: SmartFlowColors.blueSoft,
                                side: BorderSide.none,
                              ),
                            )
                            .toList(),
                      ),
                    ],
                    const SizedBox(height: 14),
                    TextFormField(
                      controller: _docRefController,
                      decoration: const InputDecoration(
                        labelText: 'CI / Referencia o Nota (Opcional)',
                        prefixIcon: Icon(Icons.edit_note_rounded),
                      ),
                    ),
                    const SizedBox(height: 12),
                    SwitchListTile.adaptive(
                      contentPadding: const EdgeInsets.symmetric(horizontal: 12, vertical: 2),
                      shape: RoundedRectangleBorder(
                        borderRadius: BorderRadius.circular(14),
                        side: BorderSide(
                          color: _saveOffline
                              ? SmartFlowColors.orangeAccent
                              : SmartFlowColors.border,
                        ),
                      ),
                      tileColor: _saveOffline
                          ? SmartFlowColors.orangeSoft
                          : SmartFlowColors.surface,
                      value: _saveOffline,
                      activeThumbColor: SmartFlowColors.orangeAccent,
                      title: const Text(
                        'Guardar en cola local (Modo Offline Hive)',
                        style: TextStyle(fontWeight: FontWeight.w600, fontSize: 14),
                      ),
                      subtitle: const Text(
                        'Se almacenará como PENDING y SyncWorker lo subirá al recuperar red.',
                        style: TextStyle(fontSize: 12),
                      ),
                      onChanged: (v) => setState(() => _saveOffline = v),
                    ),
                    const SizedBox(height: 18),
                    ElevatedButton.icon(
                      style: ElevatedButton.styleFrom(
                        backgroundColor: _saveOffline
                            ? SmartFlowColors.orangeAccent
                            : SmartFlowColors.bluePrimary,
                        foregroundColor: Colors.white,
                      ),
                      onPressed: _submitting ? null : _submit,
                      icon: _submitting
                          ? const SizedBox(
                              width: 18,
                              height: 18,
                              child: CircularProgressIndicator(
                                strokeWidth: 2,
                                color: Colors.white,
                              ),
                            )
                          : Icon(
                              _saveOffline ? Icons.save_alt_rounded : Icons.send_rounded,
                            ),
                      label: Text(
                        _submitting
                            ? 'Procesando...'
                            : (_saveOffline
                                ? 'Guardar Solicitud Offline'
                                : 'Iniciar Trámite Ahora'),
                      ),
                    ),
                  ],
                ],
              ),
            ),
          ),
        ),
      ),
    );
  }
}
