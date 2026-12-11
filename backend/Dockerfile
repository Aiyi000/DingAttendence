# 排班考勤管理系统 - 后端镜像（多阶段构建）
# 构建阶段：Maven 打包（跳过测试）；运行阶段：仅 JRE + 打好的 jar
# 注意：构建需要从 Maven Central 下载依赖，要能联网；本机曾因出口代理导致
# mvn package 失败（见 README“验证情况”），Docker 构建同样需要正常网络。

# ---- 构建阶段 ----
FROM maven:3.9.9-eclipse-temurin-17 AS build
WORKDIR /app
# 先只拷 pom，利用 Docker 层缓存：依赖不变时不重复下载
COPY pom.xml .
# 再拷源码并打包（跳过测试；测试需要数据库/钉钉 mock，不适合镜像构建）
COPY src ./src
RUN mvn -DskipTests package

# ---- 运行阶段 ----
FROM eclipse-temurin:17-jre
WORKDIR /app
# 时区：日志与打卡时间按上海时间
ENV TZ=Asia/Shanghai
COPY --from=build /app/target/attendance-system-1.0.0.jar app.jar
EXPOSE 8080
# 数据库连接等配置由 docker-compose 的 environment 传入（见 docker-compose.yml）；
# 不用 H2 profile 时不要加 --spring.profiles.active=h2
ENTRYPOINT ["java", "-jar", "app.jar"]
