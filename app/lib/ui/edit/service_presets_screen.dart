import 'dart:async';

import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../core/url_utils.dart';
import '../../state/providers.dart';

class ServicePreset {
  const ServicePreset(
    this.name,
    this.port, {
    this.scheme = 'http',
    this.path = '',
    this.note = '',
  });
  final String name;
  final int port;
  final String scheme;
  final String path;
  final String note;
}

const servicePresets = <ServicePreset>[
  ServicePreset(
    'Oh My Pi',
    3000,
    note: 'Suggested web UI port; check your setup',
  ),
  ServicePreset(
    'Pi Agent / Pi Web',
    30141,
    note: 'Pi Web default; CLI agents need a web wrapper',
  ),
  ServicePreset('DSH', 8080, note: 'Suggested web UI port; check your setup'),
  ServicePreset('code-server', 8080),
  ServicePreset('Open WebUI', 3000),
  ServicePreset('JupyterLab', 8888),
  ServicePreset('Grafana', 3000),
  ServicePreset('Portainer', 9443, scheme: 'https'),
  ServicePreset('Home Assistant', 8123),
  ServicePreset('Jellyfin', 8096),
  ServicePreset('Plex', 32400, path: '/web'),
  ServicePreset('Ollama API', 11434, note: 'API endpoint, not a chat UI'),
  ServicePreset('n8n', 5678),
  ServicePreset('Node-RED', 1880),
  ServicePreset('Uptime Kuma', 3001),
  ServicePreset('Prometheus', 9090),
  ServicePreset('Gitea', 3000),
  ServicePreset('Syncthing', 8384),
  ServicePreset('qBittorrent Web UI', 8080),
  ServicePreset('Sonarr', 8989),
  ServicePreset('Radarr', 7878),
  ServicePreset('Prowlarr', 9696),
  ServicePreset('Bazarr', 6767),
  ServicePreset(
    'AdGuard Home setup',
    3000,
    note: 'Initial setup; dashboard port may differ',
  ),
  ServicePreset('Pi-hole', 80, path: '/admin'),
  ServicePreset('Immich', 2283),
  ServicePreset('Paperless-ngx', 8000),
  ServicePreset(
    'File Browser',
    8080,
    note: 'Common container mapping; configurable',
  ),
  ServicePreset('ttyd', 7681),
  ServicePreset('Cockpit', 9090, scheme: 'https'),
  ServicePreset('Vite dev server', 5173),
  ServicePreset('Next.js dev server', 3000),
  ServicePreset('Django dev server', 8000),
  ServicePreset('Flask dev server', 5000),
];

class ServicePresetsScreen extends ConsumerStatefulWidget {
  const ServicePresetsScreen({super.key});

  @override
  ConsumerState<ServicePresetsScreen> createState() =>
      _ServicePresetsScreenState();
}

class _ServicePresetsScreenState extends ConsumerState<ServicePresetsScreen> {
  late final TextEditingController _host;
  String _search = '';
  String? _error;

  @override
  void initState() {
    super.initState();
    _host = TextEditingController(text: _defaultServer());
  }

  String _defaultServer() {
    final remembered = parseServiceUrl(
      ref.read(prefsProvider).getString('taildeck.lastServer') ?? '',
    );
    if (remembered is UrlParseOk) return _hostOnly(remembered.uri);

    // Prefer the server used by the most existing entries. Ties use grid order.
    final counts = <String, int>{};
    for (final service in ref.read(servicesProvider)) {
      final parsed = parseServiceUrl(service.url);
      if (parsed is! UrlParseOk) continue;
      final host = _hostOnly(parsed.uri);
      counts[host] = (counts[host] ?? 0) + 1;
    }
    var selected = '';
    var highestCount = 0;
    for (final entry in counts.entries) {
      if (entry.value > highestCount) {
        selected = entry.key;
        highestCount = entry.value;
      }
    }
    return selected;
  }

  String _hostOnly(Uri uri) =>
      uri.host.contains(':') ? '[${uri.host}]' : uri.host;

  @override
  void dispose() {
    _host.dispose();
    super.dispose();
  }

  void _choose(ServicePreset preset) {
    final parsed = parseServiceUrl(_host.text);
    if (parsed is! UrlParseOk) {
      setState(() => _error = 'Enter a valid server IP or hostname first');
      return;
    }
    final host = parsed.uri.host;
    final authority = host.contains(':') ? '[$host]' : host;
    final url = '${preset.scheme}://$authority:${preset.port}${preset.path}';
    unawaited(
      ref.read(prefsProvider).setString('taildeck.lastServer', authority),
    );
    debugPrint('[UI] Selected service preset: ${preset.name}');
    Navigator.of(context).pop((name: preset.name, url: url));
  }

  @override
  Widget build(BuildContext context) {
    final presets = servicePresets.where(
      (p) => p.name.toLowerCase().contains(_search),
    );
    return Scaffold(
      appBar: AppBar(title: const Text('Service presets')),
      body: Column(
        children: [
          Padding(
            padding: const EdgeInsets.all(16),
            child: Column(
              children: [
                TextField(
                  controller: _host,
                  keyboardType: TextInputType.url,
                  autocorrect: false,
                  decoration: InputDecoration(
                    labelText: 'Server IP or hostname',
                    hintText: '100.114.10.5',
                    errorText: _error,
                  ),
                  onChanged: (_) => setState(() => _error = null),
                ),
                const SizedBox(height: 12),
                TextField(
                  decoration: const InputDecoration(
                    prefixIcon: Icon(Icons.search),
                    hintText: 'Search services',
                  ),
                  onChanged: (value) =>
                      setState(() => _search = value.trim().toLowerCase()),
                ),
                const SizedBox(height: 8),
                const Text(
                  'Select a service, then review or change its port before saving. Container mappings may differ.',
                ),
              ],
            ),
          ),
          Expanded(
            child: ListView(
              children: [
                for (final preset in presets)
                  ListTile(
                    leading: const Icon(Icons.dns_outlined),
                    title: Text(preset.name),
                    subtitle: Text(
                      '${preset.scheme} · port ${preset.port}${preset.path}${preset.note.isEmpty ? '' : '\n${preset.note}'}',
                    ),
                    trailing: const Icon(Icons.chevron_right),
                    onTap: () => _choose(preset),
                  ),
                if (presets.isEmpty)
                  const ListTile(title: Text('No matching presets')),
              ],
            ),
          ),
        ],
      ),
    );
  }
}
