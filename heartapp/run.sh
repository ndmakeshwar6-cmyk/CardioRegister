#!/bin/sh
cd "$(dirname "$0")"
javac -cp lib/weka.jar -d out src/App.java && java -cp "out:lib/weka.jar" App "$@"
