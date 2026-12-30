import * as net from 'net';
import { workspace, ExtensionContext, window, commands } from 'vscode';
import {
    LanguageClient,
    LanguageClientOptions,
    StreamInfo,
} from 'vscode-languageclient/node';

let client: LanguageClient | undefined;

let transition = Promise.resolve();

export function activate(context: ExtensionContext) {
    context.subscriptions.push(
        commands.registerCommand('relang.restartLsp', restart),
        commands.registerCommand('relang.showVersion', () => {
            window.showInformationMessage('ReLang Extension v' + context.extension.packageJSON.version);
        }),
        workspace.onDidChangeConfiguration(event => {
            if (event.affectsConfiguration('relang.lsp')) {
                void restart();
            }
        })
    );
    return restart();
}

function restart() {
    transition = transition.then(startLspClient).catch(error => {
        console.error('Could not restart the ReLang language client', error);
    });
    return transition;
}

async function disposeClient() {
    const previous = client;
    client = undefined;
    try {
        await previous?.dispose();
    } catch (error) {
        // A failed start or a shutdown timeout must not block the next connection.
        console.warn('Could not dispose the ReLang language client', error);
    }
}

async function startLspClient() {
    await disposeClient();
    const config = workspace.getConfiguration('relang');
    if (!config.get<boolean>('lsp.enabled', true)) {
        return;
    }
    const port = config.get<number>('lsp.port', 8123);

    const serverOptions = (): Promise<StreamInfo> => {
        return new Promise((resolve, reject) => {
            const socket = net.connect({ port, host: '127.0.0.1' });

            socket.on('connect', () => {
                resolve({
                    reader: socket,
                    writer: socket,
                });
            });

            socket.on('error', (err) => {
                window.showWarningMessage(
                    `Could not connect to ReLang LSP server on port ${port}. ` +
                    `Start it with: ./gradlew :relang-lsp:run --args="--port ${port}".`
                );
                reject(err);
            });
        });
    };

    const clientOptions: LanguageClientOptions = {
        documentSelector: [{ scheme: 'file', language: 'relang' }],
        synchronize: { configurationSection: 'relang.inlayHints' },
    };

    client = new LanguageClient(
        'relang',
        'ReLang Language Server',
        serverOptions,
        clientOptions
    );

    try {
        await client.start();
    } catch {
        // Connection failed - LSP features won't be available but syntax highlighting still works
        console.log('ReLang LSP not available - syntax highlighting only mode');
    }
}

export async function deactivate() {
    await transition;
    await disposeClient();
}
