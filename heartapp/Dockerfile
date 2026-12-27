
FROM eclipse-temurin:17-jdk

WORKDIR /app

COPY lib/weka.jar lib/weka.jar
COPY src/ src/
COPY data/ data/
COPY web/ web/

RUN mkdir -p out && javac -cp lib/weka.jar -d out src/App.java

EXPOSE 8080

CMD ["java", "-cp", "out:lib/weka.jar", "App"]
