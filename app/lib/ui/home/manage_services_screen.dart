import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../state/providers.dart';
import 'service_actions.dart';

class ManageServicesScreen extends ConsumerWidget {
  const ManageServicesScreen({super.key});

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final services = ref.watch(servicesProvider);
    return Scaffold(
      appBar: AppBar(title: const Text('Manage services')),
      body: Column(
        children: [
          const Padding(
            padding: EdgeInsets.all(16),
            child: Text(
              'Drag handles to change order. Pinned services stay first; moving across the pin boundary changes the moved service’s pin status.',
            ),
          ),
          if (services.isEmpty)
            const Expanded(child: Center(child: Text('No services yet')))
          else
            Expanded(
              child: ReorderableListView.builder(
                buildDefaultDragHandles: false,
                itemCount: services.length,
                onReorderItem: ref.read(servicesProvider.notifier).reorder,
                itemBuilder: (context, index) {
                  final service = services[index];
                  return ListTile(
                    key: ValueKey(service.id),
                    leading: ReorderableDragStartListener(
                      index: index,
                      child: const Padding(
                        padding: EdgeInsets.all(12),
                        child: Icon(Icons.drag_handle),
                      ),
                    ),
                    title: Text(service.name),
                    subtitle: Text(
                      service.pinned ? 'Pinned' : service.url,
                      maxLines: 1,
                      overflow: TextOverflow.ellipsis,
                    ),
                    onTap: () => editService(context, ref, service),
                    trailing: IconButton(
                      tooltip: 'Delete ${service.name}',
                      icon: const Icon(Icons.delete_outline),
                      onPressed: () async {
                        final confirmed = await confirmDialog(
                          context,
                          title: 'Remove ${service.name}?',
                          body:
                              'Only this entry is removed. The server service is untouched.',
                          confirmLabel: 'Remove',
                          destructive: true,
                        );
                        if (!confirmed || !context.mounted) return;
                        ref.read(servicesProvider.notifier).remove(service.id);
                        ref.read(probeProvider.notifier).clearFor(service.id);
                      },
                    ),
                  );
                },
              ),
            ),
        ],
      ),
    );
  }
}
