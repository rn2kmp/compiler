package dev.rn2kmp.backend.typescript

import dev.rn2kmp.ir.backends.FileDestination
import dev.rn2kmp.ir.backends.GeneratedFile

internal val WEB_HOST = GeneratedFile(
    relativePath = "web/ComposeHost.ts",
    destination = FileDestination.REACT_NATIVE_PACKAGE,
    content = """
        import { createElement, useEffect, useRef, useState } from 'react';
        import type { CSSProperties } from 'react';
        import { awaitSkiko } from './kotlin/skiko.mjs';
        import type { rn2kmpMount } from './kotlin/bridge.mjs';

        export interface ViewProps {
          style?: CSSProperties;
          testID?: string;
        }

        interface HostProps extends ViewProps {
          name: string;
          mount: typeof rn2kmpMount;
          values: Record<string, unknown>;
          events: Record<string, (...args: any[]) => void>;
        }

        const viewportStyle = { width: '100%', height: '100%' };

        export function ComposeHost({ name, mount, values, events, style, testID }: HostProps) {
          const [mountFailure, setMountFailure] = useState<{ error: unknown } | null>(null);
          const host = useRef<HTMLDivElement>(null);
          const update = useRef<ReturnType<typeof rn2kmpMount> | null>(null);
          const latest = useRef({ values, events });
          useEffect(() => {
            latest.current = { values, events };
            update.current?.(values);
          }, [values, events]);
          useEffect(() => {
            const parent = host.current;
            if (!parent) return;
            const viewport = document.createElement('div');
            Object.assign(viewport.style, viewportStyle);
            const handlers = Object.fromEntries(Object.keys(latest.current.events).map(key => [
              key, (...args: any[]) => latest.current.events[key]?.(...args),
            ]));
            parent.appendChild(viewport);
            let active = true;
            void awaitSkiko.then(() => {
              if (active) update.current = mount(name, viewport, latest.current.values, handlers);
            }).catch(error => {
              if (active) setMountFailure({ error });
            });
            return () => {
              active = false;
              update.current = null;
              viewport.remove();
            };
          }, [mount, name]);
          if (mountFailure) throw mountFailure.error;
          return createElement('div', { ref: host, style, 'data-testid': testID });
        }
    """.trimIndent() + "\n",
)

internal val SKIKO_DECLARATION = GeneratedFile(
    relativePath = "web/kotlin/skiko.d.mts",
    destination = FileDestination.REACT_NATIVE_PACKAGE,
    content = "export const awaitSkiko: Promise<unknown>;\n",
)
