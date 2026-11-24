# Build agent of the nextrole pipeline: the Jenkins inbound agent (JDK 21) with Maven, Helm and git.
# Every step runs in this one container: Jenkins runs steps in the other containers of a pod with
# "kubectl exec", which fails in Docker Desktop's cluster.
# Built by scripts/jenkins-up.ps1: docker build -t nextrole.local/jenkins-agent:1 deploy/jenkins/agent
FROM maven:3.9.6-eclipse-temurin-21-alpine AS maven
FROM alpine/helm:4.3.2 AS helm

FROM jenkins/inbound-agent:3395.v6e5377b_0fb_3c-5-jdk21
COPY --from=maven /usr/share/maven /usr/share/maven
COPY --from=helm /usr/bin/helm /usr/local/bin/helm
USER root
# The repository comes from Windows and belongs to another user: let git read it anyway
RUN ln -s /usr/share/maven/bin/mvn /usr/local/bin/mvn \
 && git config --system --add safe.directory '*'
USER jenkins
ENV MAVEN_HOME=/usr/share/maven
