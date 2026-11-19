import 'package:dio/dio.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import '../../core/models/tramite_model.dart';
import '../../core/network/network_provider.dart';
import '../../core/theme/smartflow_theme.dart';
import '../../core/widgets/status_badge.dart';
import 'tramite_tracking_screen.dart';

/// Portal móvil público de consulta de trazabilidad por código, CI o nombre.
class PublicTrackingScreen extends ConsumerStatefulWidget {
  const PublicTrackingScreen({super.key});

  @override
  ConsumerState<PublicTrackingScreen> createState() => _PublicTrackingScreenState();
}

class _PublicTrackingScreenState extends ConsumerState<PublicTrackingScreen> {
  final TextEditingController _queryController = TextEditingController();
  bool _isLoading = false;
  bool _hasSearched = false;
  String? _error;
  List<TramiteModel> _results = [];

  @override
  void dispose() {
    _queryController.dispose();
    super.dispose();
  }

  Future<void> _search() async {
    final q = _queryController.text.trim();
    if (q.isEmpty) return;

    setState(() {
      _isLoading = true;
      _hasSearched = true;
      _error = null;
    });

    try {
      final dio = ref.read(dioProvider);
      final resp = await dio.get(
        '/tramites/tracking/buscar',
        queryParameters: {'q': q},
      );

      if (resp.statusCode == 200 && resp.data is List) {
        final parsed = <TramiteModel>[];
        for (final item in resp.data as List) {
          if (item is! Map) continue;
          final t = item['tramite'];
          if (t is! Map) continue;
          final id = (t['id'] ?? '').toString();
          if (id.isEmpty) continue;
          final rawCode = t['codigoSeguimiento']?.toString();
          parsed.add(
            TramiteModel(
              id: id,
              politicaId: (t['politicaNombre'] ?? t['politicaId'] ?? 'Trámite BPM').toString(),
              tenantId: (t['tenantId'] ?? '').toString(),
              codigoSeguimiento:
                  (rawCode != null && rawCode.isNotEmpty) ? rawCode : id,
              clienteId: (t['clienteId'] ?? '').toString(),
              documentoCliente: (t['documentoCliente'] ?? '').toString(),
              clienteNombre: (t['clienteNombre'] ?? '').toString(),
              estado: (t['estado'] ?? 'INICIADO').toString(),
              syncStatus: 'SYNCED',
              offlineId: id,
              usuarioId: (t['clienteId'] ?? '').toString(),
              iniciadoEn: t['iniciadoEn'] != null
                  ? DateTime.tryParse(t['iniciadoEn'].toString())
                  : null,
              finalizadoEn: t['finalizadoEn'] != null
                  ? DateTime.tryParse(t['finalizadoEn'].toString())
                  : null,
            ),
          );
        }
        setState(() {
          _results = parsed;
          _isLoading = false;
        });
      }
    } on DioException catch (e) {
      setState(() {
        _error = e.message ?? 'No se pudo consultar el tracking en producción.';
        _isLoading = false;
      });
    }
  }

  @override
  Widget build(BuildContext context) {
    return Scaffold(
      appBar: AppBar(
        title: const Text('Tracking Público'),
      ),
      body: SafeArea(
        child: Center(
          child: ConstrainedBox(
            constraints: const BoxConstraints(maxWidth: 680),
            child: Column(
              children: [
                Container(
                  width: double.infinity,
                  margin: const EdgeInsets.fromLTRB(16, 16, 16, 8),
                  padding: const EdgeInsets.all(18),
                  decoration: BoxDecoration(
                    color: Colors.white,
                    borderRadius: BorderRadius.circular(16),
                    border: Border.all(color: SmartFlowColors.border),
                  ),
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      Text(
                        'Consulta sin inicio de sesión',
                        style: Theme.of(context).textTheme.titleMedium,
                      ),
                      const SizedBox(height: 4),
                      Text(
                        'Busca por código de seguimiento (#IDM-..., tramites), CI o nombre del titular.',
                        style: Theme.of(context).textTheme.bodyMedium,
                      ),
                      const SizedBox(height: 14),
                      Row(
                        children: [
                          Expanded(
                            child: TextField(
                              controller: _queryController,
                              decoration: const InputDecoration(
                                hintText: 'Ej: IDM-58472, 7845123 o Diego...',
                                prefixIcon: Icon(Icons.qr_code_scanner_rounded),
                              ),
                              onSubmitted: (_) => _search(),
                            ),
                          ),
                          const SizedBox(width: 10),
                          ElevatedButton(
                            style: ElevatedButton.styleFrom(
                              backgroundColor: SmartFlowColors.bluePrimary,
                              foregroundColor: Colors.white,
                              padding: const EdgeInsets.symmetric(
                                horizontal: 18,
                                vertical: 16,
                              ),
                            ),
                            onPressed: _isLoading ? null : _search,
                            child: const Text('Buscar'),
                          ),
                        ],
                      ),
                    ],
                  ),
                ),
                Expanded(
                  child: _isLoading
                      ? const Center(child: CircularProgressIndicator())
                      : _error != null
                          ? Center(
                              child: Padding(
                                padding: const EdgeInsets.all(24),
                                child: Text(
                                  _error!,
                                  textAlign: TextAlign.center,
                                  style: const TextStyle(color: SmartFlowColors.danger),
                                ),
                              ),
                            )
                          : !_hasSearched
                              ? Center(
                                  child: Padding(
                                    padding: const EdgeInsets.all(28),
                                    child: Column(
                                      mainAxisSize: MainAxisSize.min,
                                      children: [
                                        Icon(
                                          Icons.travel_explore_rounded,
                                          size: 56,
                                          color: SmartFlowColors.textMuted,
                                        ),
                                        const SizedBox(height: 12),
                                        Text(
                                          'Ingresa un código o CI para ver la trazabilidad en tiempo real',
                                          textAlign: TextAlign.center,
                                          style: Theme.of(context).textTheme.bodyMedium,
                                        ),
                                      ],
                                    ),
                                  ),
                                )
                              : _results.isEmpty
                                  ? Center(
                                      child: Text(
                                        'No se encontraron trámites para esa búsqueda.',
                                        style: Theme.of(context).textTheme.bodyMedium,
                                      ),
                                    )
                                  : ListView.separated(
                                      padding: const EdgeInsets.all(16),
                                      itemCount: _results.length,
                                      separatorBuilder: (_, __) => const SizedBox(height: 12),
                                      itemBuilder: (context, index) {
                                        final item = _results[index];
                                        final accent = StatusBadge.accentColorFor(item.estado);
                                        return Card(
                                          child: InkWell(
                                            borderRadius: BorderRadius.circular(16),
                                            onTap: () {
                                              Navigator.push(
                                                context,
                                                MaterialPageRoute(
                                                  builder: (_) =>
                                                      TramiteTrackingScreen(tramite: item),
                                                ),
                                              );
                                            },
                                            child: Padding(
                                              padding: const EdgeInsets.all(16),
                                              child: Row(
                                                children: [
                                                  Container(
                                                    width: 5,
                                                    height: 54,
                                                    decoration: BoxDecoration(
                                                      color: accent,
                                                      borderRadius: BorderRadius.circular(4),
                                                    ),
                                                  ),
                                                  const SizedBox(width: 14),
                                                  Expanded(
                                                    child: Column(
                                                      crossAxisAlignment:
                                                          CrossAxisAlignment.start,
                                                      children: [
                                                        Text(
                                                          item.politicaId,
                                                          style: Theme.of(context)
                                                              .textTheme
                                                              .titleMedium,
                                                          maxLines: 1,
                                                          overflow: TextOverflow.ellipsis,
                                                        ),
                                                        const SizedBox(height: 4),
                                                        Text(
                                                          item.clienteNombre.isNotEmpty
                                                              ? '${item.clienteNombre} · #${item.codigoSeguimiento}'
                                                              : '#${item.codigoSeguimiento}',
                                                          style: Theme.of(context)
                                                              .textTheme
                                                              .bodyMedium,
                                                          maxLines: 1,
                                                          overflow: TextOverflow.ellipsis,
                                                        ),
                                                        const SizedBox(height: 8),
                                                        StatusBadge(estado: item.estado),
                                                      ],
                                                    ),
                                                  ),
                                                  const Icon(
                                                    Icons.chevron_right_rounded,
                                                    color: SmartFlowColors.textMuted,
                                                  ),
                                                ],
                                              ),
                                            ),
                                          ),
                                        );
                                      },
                                    ),
                ),
              ],
            ),
          ),
        ),
      ),
    );
  }
}
