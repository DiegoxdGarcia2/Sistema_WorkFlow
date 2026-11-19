import 'package:flutter/material.dart';
import '../theme/smartflow_theme.dart';

/// Logotipo vectorial de SmartFlow BPM (nodos de flujo azul/blanco + acento naranja).
class SmartFlowLogo extends StatelessWidget {
  final bool compact;
  final bool darkSurface;
  final bool showSubtitle;
  final bool iconOnly;

  const SmartFlowLogo({
    super.key,
    this.compact = false,
    this.darkSurface = true,
    this.showSubtitle = true,
    this.iconOnly = false,
  });

  @override
  Widget build(BuildContext context) {
    final iconSize = compact ? 36.0 : 48.0;
    final titleSize = compact ? 18.0 : 24.0;
    final subSize = compact ? 9.5 : 11.0;

    final iconWidget = Container(
      width: iconSize,
      height: iconSize,
      decoration: BoxDecoration(
        color: darkSurface ? SmartFlowColors.bluePrimary : SmartFlowColors.navy,
        borderRadius: BorderRadius.circular(compact ? 10 : 14),
        border: Border.all(
          color: Colors.white.withValues(alpha: darkSurface ? 0.18 : 0.08),
        ),
        boxShadow: [
          BoxShadow(
            color: SmartFlowColors.bluePrimary.withValues(alpha: 0.25),
            blurRadius: 12,
            offset: const Offset(0, 4),
          ),
        ],
      ),
      child: CustomPaint(
        painter: _SmartFlowMarkPainter(),
      ),
    );

    if (iconOnly) return iconWidget;

    return Row(
      mainAxisSize: MainAxisSize.min,
      children: [
        iconWidget,
        SizedBox(width: compact ? 10 : 14),
        Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          mainAxisSize: MainAxisSize.min,
          children: [
            RichText(
              text: TextSpan(
                style: TextStyle(
                  fontSize: titleSize,
                  fontWeight: FontWeight.w800,
                  letterSpacing: -0.4,
                ),
                children: [
                  TextSpan(
                    text: 'Smart',
                    style: TextStyle(
                      color: darkSurface ? Colors.white : SmartFlowColors.navy,
                    ),
                  ),
                  const TextSpan(
                    text: 'Flow',
                    style: TextStyle(
                      color: SmartFlowColors.orangeLight,
                    ),
                  ),
                ],
              ),
            ),
            if (showSubtitle) ...[
              const SizedBox(height: 1),
              Text(
                'BPM MÓVIL',
                style: TextStyle(
                  fontSize: subSize,
                  fontWeight: FontWeight.w700,
                  letterSpacing: 1.6,
                  color: darkSurface
                      ? Colors.white.withValues(alpha: 0.72)
                      : SmartFlowColors.textSecondary,
                ),
              ),
            ],
          ],
        ),
      ],
    );
  }
}

class _SmartFlowMarkPainter extends CustomPainter {
  @override
  void paint(Canvas canvas, Size size) {
    final w = size.width;
    final h = size.height;

    final pLeft = Offset(w * 0.27, h * 0.65);
    final pMid = Offset(w * 0.50, h * 0.34);
    final pRight = Offset(w * 0.74, h * 0.56);

    final linePaint = Paint()
      ..color = Colors.white.withValues(alpha: 0.92)
      ..strokeWidth = w * 0.085
      ..strokeCap = StrokeCap.round
      ..style = PaintingStyle.stroke;

    canvas.drawLine(pLeft, pMid, linePaint);
    canvas.drawLine(pMid, pRight, linePaint);

    final nodePaint = Paint()..color = Colors.white;
    final orangePaint = Paint()..color = SmartFlowColors.orangeLight;

    canvas.drawCircle(pLeft, w * 0.105, nodePaint);
    canvas.drawCircle(pMid, w * 0.115, orangePaint);
    canvas.drawCircle(pRight, w * 0.105, nodePaint);
  }

  @override
  bool shouldRepaint(covariant CustomPainter oldDelegate) => false;
}
