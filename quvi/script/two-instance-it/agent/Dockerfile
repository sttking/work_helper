# The image under test plus the tests' copy of the quvi-data tables: the agent stands only in a database that already
# holds them, and this stack runs no quvi-data. `overlay/` is empty, or holds the app.jar of `run.py --jar`.
# run.py makes the build context.
ARG AGENT_IMAGE
FROM ${AGENT_IMAGE}
COPY fixture /fixture
COPY overlay/ /app/
ENV JAVA_TOOL_OPTIONS=-Xbootclasspath/a:/fixture \
    SPRING_LIQUIBASE_CHANGE_LOG=classpath:db/changelog-with-quvi.xml
