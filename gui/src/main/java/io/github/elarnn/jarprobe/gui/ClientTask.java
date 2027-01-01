package io.github.elarnn.jarprobe.gui;

import io.github.elarnn.jarprobe.cli.BatchScan;
import io.github.elarnn.jarprobe.cli.Scan;
import io.github.elarnn.jarprobe.cli.loader.install.ClientInstaller;
import javafx.concurrent.Task;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import static io.github.elarnn.jarprobe.core.Lang.t;

final class ClientTask extends Task<List<BatchScan.Row>> {
    private final List<Path> inputs;
    private final Scan.Options options;

    ClientTask(List<Path> inputs, Scan.Options options) {
        this.inputs = List.copyOf(inputs);
        this.options = options;
    }

    @Override protected List<BatchScan.Row> call() throws Exception {
        var installer = new ClientInstaller(!options.sandbox());
        var rows = new ArrayList<BatchScan.Row>();
        for (Path jar : inputs) {
            if (isCancelled()) break;
            String name = (rows.size()+1) + " / " + inputs.size() + "   " + jar.getFileName() + "   ·   ";
            updateProgress(rows.size(),inputs.size());
            updateMessage(name + t("Checking client", "Проверка клиента"));
            try {
                var statics = new Scan.Options(options.timeout(),true,null);
                if (Scan.blockedBySignature(jar)) {
                    rows.add(new BatchScan.Row(jar.toString(), Scan.run(jar,statics),null));
                    continue;
                }
                Path client;
                try {
                    client = installer.prepare(jar,ClientInstaller.cache(!options.sandbox()),true,s -> updateMessage(name+s));
                } catch (IOException ex) {
                    if (isCancelled()) break;
                    rows.add(new BatchScan.Row(jar.toString(),Scan.run(jar,statics),ex.getMessage()));
                    continue;
                }
                if (isCancelled()) break;
                var report = Scan.run(jar,options.withClient(client),
                        phase -> updateMessage(name + switch(phase) {
                            case STATIC_ANALYSIS -> t("Static analysis","Статический анализ");
                            case DYNAMIC_RUN -> t("Client startup","Запуск клиента");
                            default -> t("Building report","Подготовка отчёта");
                        }), step -> updateMessage(name + step));
                rows.add(new BatchScan.Row(jar.toString(), report, null));
            } catch (IOException | RuntimeException e) {
                rows.add(new BatchScan.Row(jar.toString(),null,e.toString()));
            }
        }
        updateProgress(inputs.size(),inputs.size());
        return List.copyOf(rows);
    }
}
