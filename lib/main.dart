import 'dart:async';
import 'dart:convert';
import 'dart:io';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:http/http.dart' as http;
import 'package:path_provider/path_provider.dart';
import 'package:url_launcher/url_launcher.dart';
import 'package:webview_flutter/webview_flutter.dart';

void main() {
  WidgetsFlutterBinding.ensureInitialized();
  runApp(const EbApp());
}

class EbApp extends StatelessWidget {
  const EbApp({super.key});
  @override
  Widget build(BuildContext context) => MaterialApp(
        debugShowCheckedModeBanner: false,
        title: 'EB Reading',
        theme: ThemeData(colorSchemeSeed: const Color(0xFF1F6F43), useMaterial3: true),
        home: const Home(),
      );
}

class Home extends StatefulWidget {
  const Home({super.key});
  @override
  State<Home> createState() => _HomeState();
}

class _HomeState extends State<Home> with WidgetsBindingObserver {
  late final WebViewController ctl;
  static const nat = MethodChannel('eb/native');

  @override
  void initState() {
    super.initState();
    WidgetsBinding.instance.addObserver(this);
    ctl = WebViewController()
      ..setJavaScriptMode(JavaScriptMode.unrestricted)
      ..addJavaScriptChannel('EBNative', onMessageReceived: (m) => _onMsg(m.message))
      ..loadFlutterAsset('assets/index.html');
  }

  @override
  void dispose() {
    WidgetsBinding.instance.removeObserver(this);
    super.dispose();
  }

  @override
  void didChangeAppLifecycleState(AppLifecycleState s) {
    if (s == AppLifecycleState.resumed) {
      ctl.runJavaScript('window.__resume && window.__resume()');
    }
  }

  Future<void> _onMsg(String s) async {
    final m = jsonDecode(s) as Map<String, dynamic>;
    final id = m['id'];
    dynamic res;
    try {
      res = await _handle(m['cmd'] as String, (m['args'] as Map?)?.cast<String, dynamic>() ?? {});
    } catch (e) {
      res = {'error': e.toString()};
    }
    final out = jsonEncode(jsonEncode(res ?? {'ok': 1}));
    await ctl.runJavaScript('window.__resp($id,$out)');
  }

  Future<File> _stateFile() async =>
      File('${(await getApplicationDocumentsDirectory()).path}/state.json');

  Future<dynamic> _handle(String cmd, Map<String, dynamic> a) async {
    switch (cmd) {
      case 'seed':
        return jsonDecode(await rootBundle.loadString('assets/data.json'));
      case 'load':
        final f = await _stateFile();
        return {'text': await f.exists() ? await f.readAsString() : null};
      case 'save':
        final f = await _stateFile();
        await f.writeAsString(a['text'] as String);
        return {'ok': 1};
      case 'openUrl':
        await launchUrl(Uri.parse(a['url'] as String), mode: LaunchMode.externalApplication);
        return {'ok': 1};
      case 'gemini':
        return {'text': await gemini(a['key'], a['model'], a['prompt'], a['b64'])};
      default:
        // everything else is handled in Kotlin (WhatsApp listener, permissions, pending images)
        final r = await nat.invokeMethod(cmd, a);
        return r;
    }
  }

  @override
  Widget build(BuildContext context) => Scaffold(
        backgroundColor: const Color(0xFFEEF1EE),
        body: SafeArea(child: WebViewWidget(controller: ctl)),
      );
}

Future<String> gemini(dynamic key, dynamic model, dynamic prompt, dynamic b64) async {
  final m = (model == null || (model as String).isEmpty) ? 'gemini-2.5-flash' : model;
  final r = await http
      .post(
        Uri.parse('https://generativelanguage.googleapis.com/v1beta/models/$m:generateContent'),
        headers: {'content-type': 'application/json', 'x-goog-api-key': key as String},
        body: jsonEncode({
          'contents': [
            {
              'parts': [
                {'text': prompt},
                {
                  'inline_data': {'mime_type': 'image/jpeg', 'data': b64}
                }
              ]
            }
          ],
          'generationConfig': {'temperature': 0, 'responseMimeType': 'application/json'}
        }),
      )
      .timeout(const Duration(seconds: 120));
  if (r.statusCode != 200) {
    throw 'Gemini ${r.statusCode}: ${r.body.length > 200 ? r.body.substring(0, 200) : r.body}';
  }
  final j = jsonDecode(utf8.decode(r.bodyBytes));
  final parts = j['candidates'][0]['content']['parts'] as List;
  return parts.map((p) => p['text'] ?? '').join();
}
