
import com.sun.net.httpserver.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import weka.classifiers.*;
import weka.classifiers.functions.Logistic;
import weka.classifiers.trees.RandomForest;
import weka.core.*;

public class App {

    static final String[] NAMES =
        "age sex cp trestbps chol fbs restecg thalach exang oldpeak slope ca thal".split(" ");

    static final String[] CATS = {
        null, "0,1", "1,2,3,4", null, null, "0,1",
        "0,1,2", null, "0,1", null, "1,2,3", null, "3,6,7"
    };

    static final double[][] RANGE = {
        {18,100}, null, null, {70,250}, {100,600},
        null, null, {60,220}, null, {0,7}, null, {0,3}, null
    };

    static volatile Instances data;
    static volatile Classifier model;
    static volatile String report = "Model is initializing...";
    static volatile boolean ready = false;
    static volatile String trainingError = null;

    static final Path USERS = Path.of("data/users.txt");
    static final Path RECORDS = Path.of("data/patients.tsv");

    static final Map<String, String> sessions =
        new java.util.concurrent.ConcurrentHashMap<>();

    public static void main(String[] args) throws Exception {

        int port = args.length > 0
            ? Integer.parseInt(args[0])
            : Integer.parseInt(System.getenv().getOrDefault("PORT", "8080"));

        HttpServer server = HttpServer.create(
            new InetSocketAddress("0.0.0.0", port), 0
        );

        server.createContext("/", App::route);
        server.setExecutor(java.util.concurrent.Executors.newFixedThreadPool(10));

        // Start the HTTP server immediately.
        server.start();

        System.out.println("CardioRegister server listening on port " + port);
        System.out.println("Your service is now accepting requests.");

        // Train the ML model in the background.
        Thread trainingThread = new Thread(() -> {
            try {
                train();
                ready = true;
                System.out.println("ML model training completed successfully!");
            } catch (Exception e) {
                trainingError = e.getMessage();
                e.printStackTrace();
                System.err.println("Model training failed: " + e.getMessage());
            }
        });

        trainingThread.setName("ML-Training");
        trainingThread.setDaemon(true);
        trainingThread.start();
    }

    static void train() throws Exception {

        StringBuilder arff = new StringBuilder("@relation heart\n");

        for (int i = 0; i < NAMES.length; i++) {
            arff.append("@attribute ")
                .append(NAMES[i]).append(" ")
                .append(CATS[i] == null ? "numeric" : "{" + CATS[i] + "}")
                .append("\n");
        }

        arff.append("@attribute disease {no,yes}\n@data\n");

        for (String line : Files.readAllLines(
            Path.of("data/processed.cleveland.data"))) {

            if (line.isBlank() || line.contains("?")) continue;

            String[] v = line.trim().split(",");

            for (int i = 0; i < NAMES.length; i++) {
                arff.append(
                    CATS[i] == null
                        ? v[i]
                        : String.valueOf((int) Double.parseDouble(v[i]))
                ).append(',');
            }

            arff.append(
                Double.parseDouble(v[13]) > 0 ? "yes\n" : "no\n"
            );
        }

        data = new Instances(new StringReader(arff.toString()));
        data.setClassIndex(data.numAttributes() - 1);

        RandomForest forest = new RandomForest();
        forest.setNumTrees(300);

        Classifier[] models = {
            forest,
            new Logistic()
        };

        String[] labels = {
            "Random forest",
            "Logistic regression"
        };

        StringBuilder out = new StringBuilder();

        out.append("Rows used: ")
            .append(data.numInstances())
            .append("\n10-fold cross-validation\n");

        double best = -1;
        String chosen = "";
        Classifier bestModel = null;

        for (int i = 0; i < models.length; i++) {

            Evaluation e = new Evaluation(data);

            e.crossValidateModel(
                models[i], data, 10, new Random(42)
            );

            double[][] m = e.confusionMatrix();

            out.append(String.format(
                "%n%s%n  accuracy %.1f%%, recall %.1f%%, ROC area %.3f%n"
                + "  healthy: %.0f correct, %.0f false alarms%n"
                + "  disease: %.0f caught, %.0f missed%n",
                labels[i],
                e.pctCorrect(),
                100 * e.recall(1),
                e.areaUnderROC(1),
                m[0][0], m[0][1], m[1][1], m[1][0]
            ));

            if (e.areaUnderROC(1) > best) {
                best = e.areaUnderROC(1);
                bestModel = models[i];
                chosen = labels[i];
            }
        }

        bestModel.buildClassifier(data);

        model = bestModel;

        report = out + "\nModel in use: " + chosen;

        System.out.println(report);
    }

    static void route(HttpExchange x) throws IOException {

        try {

            String path = x.getRequestURI().getPath();

            if (path.equals("/")) {
                send(x, 200, "text/html",
                    Files.readString(Path.of("web/index.html")));
                return;
            }

            if (path.equals("/app.js")) {
                send(x, 200, "text/javascript",
                    Files.readString(Path.of("web/app.js")));
                return;
            }

            if (path.equals("/heart.png")) {

                byte[] img = Files.readAllBytes(
                    Path.of("web/heart.png")
                );

                x.getResponseHeaders().set(
                    "Content-Type", "image/png"
                );

                x.sendResponseHeaders(200, img.length);
                x.getResponseBody().write(img);
                x.close();
                return;
            }

            if (path.equals("/health")) {
                send(x, 200, "text/plain", "CardioRegister is running");
                return;
            }

            String cookie = String.valueOf(
                x.getRequestHeaders().getFirst("Cookie")
            );

            String sid = cookie.replaceAll(
                ".*sid=([\\w-]+).*", "$1"
            );

            String user = sessions.get(sid);

            Map<String, String> f = form(
                new String(
                    x.getRequestBody().readNBytes(4000),
                    StandardCharsets.UTF_8
                )
            );

            if (path.equals("/me")) {

                send(x, 200, "text/plain",
                    user != null ? user :
                    Files.exists(USERS) ? "?login" : "?setup");

            } else if (path.equals("/login")) {

                login(x, f);

            } else if (user == null) {

                send(x, 401, "text/plain", "Please sign in");

            } else if (path.equals("/logout")) {

                sessions.remove(sid);
                send(x, 200, "text/plain", "ok");

            } else if (path.equals("/model")) {

                if (!ready) {
                    send(x, 503, "text/plain",
                        trainingError != null
                            ? "Model training failed: " + trainingError
                            : "Model is still initializing. Please wait.");
                    return;
                }

                send(x, 200, "text/plain", report);

            } else if (path.equals("/records")) {

                send(x, 200, "text/plain",
                    Files.exists(RECORDS)
                        ? Files.readString(RECORDS) : "");

            } else if (path.equals("/predict")) {

                if (!ready) {
                    send(x, 503, "text/plain",
                        "ML model is still initializing. Please try again.");
                    return;
                }

                predict(x, f);

            } else {

                send(x, 404, "text/plain", "Not found");
            }

        } catch (Exception e) {

            e.printStackTrace();

            try {
                send(x, 400, "text/plain",
                    "Check your input: " + e.getMessage());
            } catch (IOException ignored) {}
        }
    }

    static Map<String, String> form(String body) {

        Map<String, String> m = new HashMap<>();

        for (String pair : body.split("&")) {

            String[] kv = pair.split("=", 2);

            if (kv.length == 2) {
                m.put(
                    kv[0],
                    URLDecoder.decode(
                        kv[1], StandardCharsets.UTF_8
                    )
                );
            }
        }

        return m;
    }

    static String hash(String password, byte[] salt)
        throws Exception {

        var spec = new javax.crypto.spec.PBEKeySpec(
            password.toCharArray(), salt, 120000, 256
        );

        return Base64.getEncoder().encodeToString(
            javax.crypto.SecretKeyFactory
                .getInstance("PBKDF2WithHmacSHA256")
                .generateSecret(spec)
                .getEncoded()
        );
    }

    static void login(HttpExchange x, Map<String, String> f)
        throws Exception {

        String name = f.getOrDefault("user", "")
            .replaceAll("[^\\w .-]", "").trim();

        String pass = f.getOrDefault("password", "");

        if (name.isEmpty() || pass.length() < 8) {
            throw new IllegalArgumentException(
                "Enter a name and a password of 8 or more characters"
            );
        }

        if (!Files.exists(USERS)) {

            byte[] salt = new java.security.SecureRandom()
                .generateSeed(16);

            Files.writeString(
                USERS,
                name + "\t"
                + Base64.getEncoder().encodeToString(salt)
                + "\t" + hash(pass, salt)
            );
        }

        String[] u = Files.readString(USERS).split("\t");

        if (!u[0].equals(name)
            || !u[2].equals(
                hash(pass, Base64.getDecoder().decode(u[1]))
            )) {

            send(x, 401, "text/plain",
                "Name or password is wrong");
            return;
        }

        String sid = UUID.randomUUID().toString();

        sessions.put(sid, name);

        x.getResponseHeaders().set(
            "Set-Cookie",
            "sid=" + sid + "; HttpOnly; SameSite=Strict; Path=/"
        );

        send(x, 200, "text/plain", name);
    }

    static void predict(HttpExchange x, Map<String, String> form)
        throws Exception {

        String patient = form.getOrDefault("patient", "")
            .replaceAll("[\\t\\r\\n]", " ").trim();

        if (patient.isEmpty()) {
            throw new IllegalArgumentException(
                "Enter the patient's name or ID"
            );
        }

        Instance row = new Instance(data.numAttributes());
        row.setDataset(data);

        StringJoiner inputs = new StringJoiner("&");

        for (int i = 0; i < NAMES.length; i++) {

            String s = form.getOrDefault(NAMES[i], "").trim();

            if (CATS[i] != null) {

                row.setValue(i, s);

            } else {

                double d = Double.parseDouble(s);

                if (!(d >= RANGE[i][0] && d <= RANGE[i][1])) {
                    throw new IllegalArgumentException(
                        NAMES[i] + " must be between "
                        + RANGE[i][0] + " and " + RANGE[i][1]
                    );
                }

                row.setValue(i, d);
            }

            inputs.add(
                NAMES[i] + "=" + URLEncoder.encode(s, "UTF-8")
            );
        }

        double p = model.distributionForInstance(row)[1];

        StringJoiner factors = new StringJoiner(",");

        for (int i = 0; i < NAMES.length; i++) {

            Instance typical = (Instance) row.copy();
            typical.setDataset(data);

            typical.setValue(i, data.meanOrMode(i));

            long delta = Math.round(
                100 * (
                    p - model.distributionForInstance(typical)[1]
                )
            );

            if (delta != 0) {
                factors.add(NAMES[i] + ":" + delta);
            }
        }

        String line = String.join(
            "\t",
            "" + System.currentTimeMillis(),
            patient,
            "" + Math.round(100 * p),
            inputs.toString(),
            factors.toString()
        );

        Files.writeString(
            RECORDS,
            line + "\n",
            StandardOpenOption.CREATE,
            StandardOpenOption.APPEND
        );

        send(x, 200, "text/plain", line);
    }

    static void send(
        HttpExchange x, int code, String type, String body
    ) throws IOException {

        byte[] b = body.getBytes(StandardCharsets.UTF_8);

        x.getResponseHeaders().set(
            "Content-Type", type + "; charset=utf-8"
        );

        x.sendResponseHeaders(code, b.length);

        try (OutputStream o = x.getResponseBody()) {
            o.write(b);
        }
    }
}
