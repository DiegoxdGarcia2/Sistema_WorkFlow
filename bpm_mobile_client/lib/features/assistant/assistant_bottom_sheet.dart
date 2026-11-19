import 'package:dio/dio.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_tts/flutter_tts.dart';
import 'package:speech_to_text/speech_to_text.dart' as stt;
import '../../core/navigation/navigation_service.dart';
import '../../core/network/network_provider.dart';
import '../../core/theme/smartflow_theme.dart';

class AssistantBottomSheet extends ConsumerStatefulWidget {
  const AssistantBottomSheet({super.key});

  @override
  ConsumerState<AssistantBottomSheet> createState() => _AssistantBottomSheetState();
}

class _AssistantBottomSheetState extends ConsumerState<AssistantBottomSheet> {
  final stt.SpeechToText _speech = stt.SpeechToText();
  final FlutterTts _flutterTts = FlutterTts();
  final TextEditingController _promptController = TextEditingController();

  bool _isListening = false;
  bool _isProcessing = false;

  static const List<String> _quickPrompts = [
    'Quiero solicitar instalación de medidor eléctrico',
    'Necesito inspección técnica de suministro',
    'Solicitar cambio de tarifa eléctrica',
  ];

  @override
  void initState() {
    super.initState();
    _initTts();
  }

  Future<void> _initTts() async {
    try {
      await _flutterTts.setLanguage('es-ES');
      await _flutterTts.setSpeechRate(0.45);
      await _flutterTts.setPitch(1.0);
    } catch (e) {
      debugPrint('Error initializing TTS: $e');
    }
  }

  @override
  void dispose() {
    _promptController.dispose();
    _speech.stop();
    super.dispose();
  }

  Future<void> _toggleListen() async {
    if (!_isListening) {
      final available = await _speech.initialize(
        onStatus: (val) {
          if (val == 'done' && mounted) {
            setState(() => _isListening = false);
          }
        },
        onError: (val) {
          debugPrint('Speech error: $val');
          if (mounted) {
            setState(() => _isListening = false);
          }
        },
      );

      if (available) {
        setState(() => _isListening = true);
        _speech.listen(
          onResult: (val) {
            if (mounted) {
              setState(() => _promptController.text = val.recognizedWords);
            }
          },
          listenOptions: stt.SpeechListenOptions(localeId: 'es_ES'),
        );
      }
    } else {
      setState(() => _isListening = false);
      _speech.stop();
    }
  }

  Future<void> _submitPrompt() async {
    final prompt = _promptController.text.trim();
    if (prompt.isEmpty) return;

    if (_isListening) {
      _speech.stop();
      setState(() => _isListening = false);
    }

    setState(() => _isProcessing = true);
    try {
      final dio = ref.read(dioProvider);
      final response = await dio.post(
        '/tramites/ai-iniciar',
        data: {'prompt': prompt},
      );

      final data = response.data as Map<String, dynamic>;
      if (mounted) {
        final msg = data['message']?.toString() ?? 'Solicitud procesada por SmartFlow IA.';
        _flutterTts.speak(msg);

        final bool success = data['success'] == true;
        final bool tieneReq = data['tienePrerrequisitos'] == true;
        final List<dynamic> reqs = (data['requisitosIniciales'] as List?) ?? const [];

        Navigator.pop(context, success);
        scaffoldMessengerKey.currentState?.showSnackBar(
          SnackBar(
            content: Text(
              tieneReq
                  ? '$msg (${reqs.join(", ")})'
                  : (success ? '¡Trámite Creado! $msg' : 'IA: $msg'),
              style: const TextStyle(fontWeight: FontWeight.w500, color: Colors.white),
            ),
            backgroundColor: success ? SmartFlowColors.success : SmartFlowColors.warning,
            duration: const Duration(seconds: 12),
            behavior: SnackBarBehavior.floating,
            shape: RoundedRectangleBorder(borderRadius: BorderRadius.circular(12)),
            action: SnackBarAction(
              label: 'Cerrar',
              textColor: Colors.white,
              onPressed: () {
                scaffoldMessengerKey.currentState?.hideCurrentSnackBar();
              },
            ),
          ),
        );
      }
    } on DioException catch (e) {
      debugPrint('Error en la inferencia AI: ${e.response?.data}');
      if (mounted) {
        final errMsg = e.response?.data is Map
            ? (e.response?.data['message']?.toString() ?? 'Error de conexión con IA.')
            : 'Error de conexión con SmartFlow IA.';
        _flutterTts.speak(errMsg);
        Navigator.pop(context, false);
        scaffoldMessengerKey.currentState?.showSnackBar(
          SnackBar(
            content: Text(
              errMsg,
              style: const TextStyle(fontWeight: FontWeight.w500, color: Colors.white),
            ),
            backgroundColor: SmartFlowColors.danger,
            duration: const Duration(seconds: 10),
            behavior: SnackBarBehavior.floating,
            shape: RoundedRectangleBorder(borderRadius: BorderRadius.circular(12)),
          ),
        );
      }
    } finally {
      if (mounted) {
        setState(() => _isProcessing = false);
      }
    }
  }

  @override
  Widget build(BuildContext context) {
    return Container(
      decoration: const BoxDecoration(
        color: SmartFlowColors.navy,
        borderRadius: BorderRadius.vertical(top: Radius.circular(24)),
      ),
      child: SafeArea(
        child: SingleChildScrollView(
          padding: EdgeInsets.only(
            top: 16,
            left: 22,
            right: 22,
            bottom: MediaQuery.of(context).viewInsets.bottom + 24,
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
                      margin: const EdgeInsets.only(bottom: 18),
                      decoration: BoxDecoration(
                        color: Colors.white.withValues(alpha: 0.25),
                        borderRadius: BorderRadius.circular(2),
                      ),
                    ),
                  ),
                  Row(
                    children: [
                      Container(
                        padding: const EdgeInsets.all(10),
                        decoration: BoxDecoration(
                          color: SmartFlowColors.orangeAccent,
                          borderRadius: BorderRadius.circular(12),
                        ),
                        child: const Icon(
                          Icons.auto_awesome_rounded,
                          color: Colors.white,
                          size: 22,
                        ),
                      ),
                      const SizedBox(width: 12),
                      const Expanded(
                        child: Column(
                          crossAxisAlignment: CrossAxisAlignment.start,
                          children: [
                            Text(
                              'Asistente Cognitivo SmartFlow',
                              style: TextStyle(
                                color: Colors.white,
                                fontSize: 18,
                                fontWeight: FontWeight.w700,
                              ),
                            ),
                            Text(
                              'Escribe o dicta qué trámite deseas iniciar.',
                              style: TextStyle(
                                color: Colors.white70,
                                fontSize: 13,
                              ),
                            ),
                          ],
                        ),
                      ),
                    ],
                  ),
                  const SizedBox(height: 16),
                  Wrap(
                    spacing: 8,
                    runSpacing: 8,
                    children: _quickPrompts
                        .map(
                          (q) => ActionChip(
                            backgroundColor: SmartFlowColors.blueDark,
                            side: BorderSide(
                              color: SmartFlowColors.bluePrimary.withValues(alpha: 0.45),
                            ),
                            label: Text(
                              q,
                              style: const TextStyle(color: Colors.white, fontSize: 12),
                            ),
                            onPressed: () => setState(() => _promptController.text = q),
                          ),
                        )
                        .toList(),
                  ),
                  const SizedBox(height: 16),
                  TextField(
                    controller: _promptController,
                    maxLines: 2,
                    style: const TextStyle(color: Colors.white),
                    decoration: InputDecoration(
                      hintText: 'Ej: Quiero solicitar la instalación de un medidor...',
                      hintStyle: TextStyle(color: Colors.white.withValues(alpha: 0.45)),
                      filled: true,
                      fillColor: Colors.white.withValues(alpha: 0.08),
                      border: OutlineInputBorder(
                        borderRadius: BorderRadius.circular(14),
                        borderSide: BorderSide(
                          color: Colors.white.withValues(alpha: 0.18),
                        ),
                      ),
                      enabledBorder: OutlineInputBorder(
                        borderRadius: BorderRadius.circular(14),
                        borderSide: BorderSide(
                          color: Colors.white.withValues(alpha: 0.18),
                        ),
                      ),
                      suffixIcon: IconButton(
                        icon: Icon(
                          _isListening ? Icons.mic_rounded : Icons.mic_none_rounded,
                          color: _isListening
                              ? SmartFlowColors.orangeLight
                              : Colors.white70,
                        ),
                        tooltip: _isListening ? 'Detener dictado' : 'Dictar por voz',
                        onPressed: _toggleListen,
                      ),
                    ),
                    onSubmitted: (_) => _submitPrompt(),
                  ),
                  const SizedBox(height: 18),
                  ElevatedButton.icon(
                    style: ElevatedButton.styleFrom(
                      backgroundColor: SmartFlowColors.orangeAccent,
                      foregroundColor: Colors.white,
                    ),
                    onPressed: _isProcessing ? null : _submitPrompt,
                    icon: _isProcessing
                        ? const SizedBox(
                            height: 18,
                            width: 18,
                            child: CircularProgressIndicator(
                              color: Colors.white,
                              strokeWidth: 2,
                            ),
                          )
                        : const Icon(Icons.send_rounded),
                    label: Text(
                      _isProcessing ? 'Analizando con Groq IA...' : 'Iniciar con IA',
                    ),
                  ),
                ],
              ),
            ),
          ),
        ),
      ),
    );
  }
}
