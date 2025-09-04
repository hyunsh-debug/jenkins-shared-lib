def call(Map args){
    String envLabel = (args.agent == null || args.agent.empty) ? 'master' : args.agent
    String envJdk = (args.jdk == null || args.jdk.empty) ? 'jdk1.8.0_231' : args.jdk
    String envMaven = (args.maven == null || args.maven.empty) ? 'maven_3_8_1' : args.maven

    initArgsFunction(args)

    pipeline {

        agent {
            label envLabel
        }

        tools {
            jdk envJdk
            maven envMaven
        }

        stages {
            stage('Init'){
                steps {
                    echo "\n### Start Init ###"
                    initTargetFunction()
                    initShellFunction()
                    echo "### End Init ###"
                }
            }

            stage('Checkout') {
                when {
                    expression { stageStatus }
                }
                steps {
                    echo "\n### Start Checkout ###"
                    checkoutFunction()
                    echo "### End Checkout ###"
                }
            }

            stage('Build') {
                when {
                    expression { stageStatus }
                }
                steps {
                    echo "\n### Start Build ###"
                    buildFunction()
                    echo "### End Build ###"
                }
            }

            stage('Put') {
                when {
                    expression { stageStatus }
                }
                steps {
                    echo "\n### Start Put ###"
                    putFunction()
                    echo "${deployGroup}"
                    echo "### End Put ###"
                }
            }

            stage('First-Deploy'){
                when {
                    expression { stageStatus }
                }
                steps {
                    echo "\n### Start First-Deploy"
                    script {
                        targetHost = deployGroup.host[0]

                        if(targetHost.status.equals("PUT") && stageStatus) {
                            sourceDeployFunction(targetHost)
                        }

                    }
                    echo "${deployGroup}"
                    echo "### End First-Deploy"

                }
            }

            stage('First-Restart') {
                when {
                    expression { stageStatus }
                }
                steps {
                    echo "\n### Start First-Restart"
                    script {
                        def restartTargetList = []
                        targetHost = deployGroup.host[0]

                        if(targetHost.status.equals("DEPLOY")) {
                            deployGroup.instance.each { item ->
                                if(targetHost.user.equals(item.user)
                                        && targetHost.password.equals(item.password)
                                        && targetHost.host.equals(item.host)) {

                                    restartTargetList.add(item)
                                }
                            }
                        }
                        parallelRestartFunction(restartTargetList, "First-Restart")
                    }
                    echo "${deployGroup}"
                    echo "### End First-Restart"

                }
            }

            stage('First-Check') {
                when {
                    expression { stageStatus }
                }
                steps {
                    echo "\n### Start First-Check"
                    script {
                        echo "Waiting for WAS Start"
                        sleep time: startWaitTime, unit: 'MILLISECONDS'
                        deployGroup.instance.each { item ->
                            if(item.status.equals("RESTART")) {
                                healthCheckFunction(item, "First-Check")
                            }
                        }
                    }
                    echo "${deployGroup}"
                    echo "### End First-Check"
                }
            }

            stage('Other-Deploy'){
                when {
                    expression { stageStatus }
                }
                steps {
                    echo "\n### Start Other-Deploy"
                    script {
                        deployGroup.host.each { targetHost ->
                            if(targetHost.status.equals("PUT") && stageStatus) {
                                sourceDeployFunction(targetHost)
                            }
                        }

                    }
                    echo "${deployGroup}"
                    echo "### End Other-Deploy"

                }
            }

            stage('Other-Restart') {
                when {
                    expression { stageStatus }
                }
                steps {
                    echo "\n### Start Other-Restart"
                    script {
                        def restartTargetList = []
                        deployGroup.instance.each { item ->
                            if(item.status.equals("S")){
                                restartTargetList.add(item)
                            }
                        }

                        if(!restartTargetList.isEmpty()){
                            parallelRestartFunction(restartTargetList, "Other-Restart")
                        }
                    }
                    echo "${deployGroup}"
                    echo "### End Other-Restart"

                }
            }


            stage('RollBack') {
                when {
                    expression { !rollbackStatus }
                }
                steps {
                    echo "\n### Start RollBack ###"
                    rollbackFunction()
                    echo "${deployGroup}"
                    echo "End RollBack"
                }
            }
        }
    }
}

String homePath
String deployPath
String nowDate
String gitUrl
String gitCredentialsId
String gitBranch
String packaging
String orgFileName
String archiveFileName
String archivePath
String deployStep
String tempPath
String backupPath
String startSh
String stopSh
String startWaitTime
String restartWaitTime
String errorStage
String errorStep


def envDeployList
def deployGroup
def targetHost
def remote
def shell
def errorHost
def errorInstance

boolean stageStatus
boolean rollbackStatus


def initArgsFunction(Map args) {
    homePath = args.homePath
    deployPath = args.deployPath
    nowDate = new Date(System.currentTimeMillis()).format('yyyyMMdd')
    gitUrl = args.gitUrl
    gitCredentialsId = args.gitCredentialsId
    gitBranch = args.gitBranch
    packaging = (args.packaging == null || args.packaging.empty) ? 'war' : args.packaging
    orgFileName = "${args.target}.${packaging}"
    archiveFileName = "${args.target}_${nowDate}_${env.BUILD_ID}.${packaging}"
    archivePath = "${homePath}/archive"
    deployStep = ""
    tempPath = "${deployPath}_temp"
    backupPath = "${deployPath}_backup"
    startSh = (args.startSh == null || args.startSh.empty) ? 'start.sh' : args.startSh
    stopSh = (args.stopSh == null || args.stopSh.empty) ? 'stop.sh' : args.stopSh
    startWaitTime = (args.startWaitTime == null || args.startWaitTime.empty) ? '2000' : args.startWaitTime
    restartWaitTime = (args.restartWaitTime == null || args.restartWaitTime.empty) ? '3000' : args.restartWaitTime
    errorStage = ""
    errorStep = ""

    envDeployList = args.deployList
    deployGroup = [:]
    targetHost = []
    remote = [:]
    shell = [:]
    errorHost = [:]
    errorInstance = []

    stageStatus = true
    rollbackStatus = true
}

def initTargetFunction(){
    try {
        def hostList = []
        def instanceList = []

        envDeployList.each { item ->
            def hostInfo = [:]
            def instanceSplit = item.instance.split(",")
            int instanceListSize = instanceSplit.size()
            def instancePortList = item.instancePort.split(",")

            String user = item.user.trim()
            String password = item.password.trim()
            String host = item.host.trim()

            hostInfo.user = user
            hostInfo.password = password
            hostInfo.host = host
            hostInfo.status = "S"

            if (!hostList.contains(hostInfo)) {
                hostList.add(hostInfo)
            }

            for (int i = 0; i < instanceListSize; i++){
                def targetInfo = [:]

                remote.name = host
                remote.host = host
                remote.user = user
                remote.password = password
                remote.allowAnyHosts = 'true'

                String instance = instanceSplit[i].trim()
                String port = instancePortList[i].trim()
                String instancePath = sshCommand remote: remote, command: "find ${homePath} -type d -path '*tomcat*' -name ${instance}"
                String instanceStartsh = sshCommand remote: remote, command: "find ${homePath} -path '*${instance}*${startSh}'"
                String instanceStopsh = sshCommand remote: remote, command: "find ${homePath} -path '*${instance}*${stopSh}'"

                if(instancePath == null || instancePath.empty) {
                    throw new Exception("Invalid instance name")
                } 

                if(instanceStartsh == null || instanceStartsh.empty || instanceStopsh == null || instanceStopsh.empty) {
                    throw new Exception("Not exist 'start.sh' or 'stop.sh'")
                }

                targetInfo.user = user
                targetInfo.password = password
                targetInfo.host = host
                targetInfo.instance = instance
                targetInfo.port = port
                targetInfo.status = "S"
                targetInfo.instancePath = instancePath
                targetInfo.startSh = "./${startSh}"
                targetInfo.stopSh = "./${stopSh}"

                instanceList.add(targetInfo)
            }
        }

        deployGroup.host = hostList
        deployGroup.hostSize = hostList.size()
        deployGroup.instance = instanceList
        deployGroup.instanceSize = instanceList.size()
    } catch (ex) {
        stageStatus = false
        echo "${ex}"
    }
}

def initShellFunction() {
    shell.mkdirArchive = "mkdir -p ${archivePath}"
    shell.mkdirDeploy = "mkdir -p ${deployPath}"
    shell.mkdirTemp = "mkdir -p ${tempPath}"

    shell.deleteTemp = "rm -rf ${tempPath}"
    shell.deleteBackup = "rm -rf ${backupPath}"
    shell.deleteDeploy = "rm -rf ${deployPath}"

    shell.unzipPackaging = "unzip -q ${archivePath}/${archiveFileName} -d ${tempPath}"

    shell.mvDeployToBackup = "mv ${deployPath} ${backupPath}"
    shell.mvTempToDeploy = "mv ${tempPath} ${deployPath}"
    shell.mvDeployToTemp = "mv ${deployPath} ${tempPath}"
    shell.mvBackupToDeploy = "mv ${backupPath} ${deployPath}"
}

def checkoutFunction() {
    try {
        checkout([$class            : 'GitSCM',
                  branches          : [[name: gitBranch]],
                  extensions        : [],
                  userRemoteConfigs : [[credentialsId: gitCredentialsId, url: gitUrl]]
        ])
    } catch (ex) {
        stageStatus = false
        echo "Checkout error : ${ex}"
    }
}

def buildFunction() {
    try {
        sh "mvn clean package -U -DskipTests"
    } catch (ex) {
        stageStatus = false
        echo "Build error : ${ex}"
    }
}

def putFunction() {
    try {
        deployGroup.host.each { item ->
            remote.name = item.host
            remote.host = item.host
            remote.user = item.user
            remote.password = item.password
            remote.allowAnyHosts = 'true'

            try {
                sshCommand remote: remote, command: shell.mkdirArchive
            } catch (ex) {
                echo "INFO : ${ex}"
            }

            sshPut remote: remote, from: "target/${orgFileName}", into: "${archivePath}/${archiveFileName}"
            item.status = "PUT"
        }
    } catch (ex) {
        stageStatus = false
        echo "PUT error: ${ex}"
    }
}


def sourceDeployFunction(def targetHost) {
    String step = ""
    try {
        remote.name = targetHost.host
        remote.host = targetHost.host
        remote.user = targetHost.user
        remote.password = targetHost.password
        remote.allowAnyHosts = 'true'


        step = "DEPLOY_INIT"

        try {
            sshCommand remote: remote, command: shell.mkdirDeploy
        } catch (ex) {
            echo "INFO : ${ex}"
        }

        sshCommand remote: remote, command: shell.deleteTemp
        sshCommand remote: remote, command: shell.deleteBackup
        sshCommand remote: remote, command: shell.mkdirTemp

        //TEMP
        step = "DEPLOY_TEMP"
        sshCommand remote: remote, command: shell.unzipPackaging

        //BACKUP
        step = "DEPLOY_BACKUP"
        sshCommand remote: remote, command: shell.mvDeployToBackup

        //DEPLOY
        step = "DEPLOY_DEPLOY"
        sshCommand remote: remote, command: shell.mvTempToDeploy

        //SUCCESS
        step = "DEPLOY"

    } catch (ex) {
        errorHandlerFunction(false, false, "First-Deploy", targetHost, ex as String)
    }

    targetHost.status = step
}

def parallelRestartFunction(def restartTargetList, String step) {
    try {
        def stepsForParallel = [:] as java.lang.Object
        restartTargetList.each { item ->
            String user = item.user
            String password = item.password
            String host = item.host
            String status = item.status

            stepsForParallel[item.instance] = {
                node('master') {
                    stage("${item.instance}_${step}"){
                        def result = restartFunction(item)

                        if(!result.status.equals("RESTART")){
                            throw new Exception(result.errorMsg)
                        }
                    }
                }
            }

        }
        parallel stepsForParallel
    } catch (ex) {
        errorHandlerFunction(false, false, step, targetHost, ex as String)
    }
}


def restartFunction(def item) {
    def result = [:]

    try {
        def remoteLocal = [:] as java.lang.Object
        remoteLocal.name = item.host
        remoteLocal.host = item.host
        remoteLocal.user = item.user
        remoteLocal.password = item.password
        remoteLocal.allowAnyHosts = 'true'

        //stop
        timeout(time: 5, unit: 'MINUTES') {
            sshCommand remote: remoteLocal, command: "cd ${item.instancePath} && ${item.stopSh}"
        }
        //wait
        sleep time: restartWaitTime, unit: 'MILLISECONDS'

        //start
        timeout(time: 5, unit: 'MINUTES') {
            sshCommand remote: remoteLocal, command: "cd ${item.instancePath} && ${item.startSh}"
        }
        result.status = "RESTART"
    } catch (ex) {
        result.errorMsg = ex as String
        result.status = "FAIL"
    }
    item.status = result.status
    return result
}


def healthCheckFunction(def targetInstance, String stage) {
    String result = ""

    try {
        def remoteLocal = [:]

        String host = targetInstance.host
        String user = targetInstance.user
        String password = targetInstance.password
        String port = targetInstance.port

        remoteLocal.name = host
        remoteLocal.host = host
        remoteLocal.user = user
        remoteLocal.password = password
        remoteLocal.allowAnyHosts = 'true'

        result = sshCommand remote: remoteLocal, command:  "netstat -an | grep :${port} > /dev/null && echo 'RUNNING' || echo 'NOT RUNNING'"

        if(!'RUNNING'.equals(result)){
            throw new Exception("[HealthCheck FAIL] => ${targetInstance}")
        }
    } catch (ex) {
        errorHandlerFunction(false, false, stage, targetInstance, ex as String)
    }
    targetInstance.status = result
}

def rollbackFunction() {
    switch (errorStage) {
        case "First-Deploy":
            echo "RollBack Start [Error-Stage: First-Deploy]"
            deployRollback()
            break
        case "First-Restart":
            echo "RollBack Start [Error-Stage: First-Restart]"
            deployRollbackAndRestart()
            break
        case "First-Check":
            echo "RollBack Start [Error-Stage: First-HealthCheck]"
            deployRollbackAndRestart()
            break
        case "Other-Deploy":
            echo "RollBack Start [Error-Stage: Other-Deploy]"
            deployRollbackAndRestart()
            break
        case "Other-Restart":
            echo "RollBack Start [Error-Stage: Other-Restart]"
            deployRollbackAndRestart()
            break
    }
}

def deployRollback() {
    try {
        deployGroup.host.each { item ->
            remote.name = item.host
            remote.host = item.host
            remote.user = item.user
            remote.password = item.password

            if("DEPLOY".contains(item.status)) {
                switch (item.status) {
                    case "DEPLOY":
                        sshCommand remote: remote, command: shell.deleteDeploy
                        sshCommand remote: remote, command: shell.mvBackupToDeploy
                        break
                    case "DEPLOY_DEPLOY":
                        sshCommand remote: remote, command: shell.mvBackupToDeploy
                        break
                }
                sshCommand remote: remote, command: shell.deleteTemp
            }
        }
    } catch (ex) {
        echo "Rollback Error: ${ex}"
    }
}

def deployRollbackAndRestart(){
    //Source Rollback
    deployRollback()

    //Restart
    def restartTargetList = []
    deployGroup.instance.each { item ->
        String status = item.status

        if(!"S".equals(status)){
            restartTargetList.add(item)
        }
    }

    parallelRestartFunction(restartTargetList, "Rollback-Restart")
}

def errorHandlerFunction(boolean isStage, boolean isRollback, String stage, def target, String exceptionMessage) {
    stageStatus = isStage
    rollbackStatus = isRollback
    errorStage = stage

    echo "Error stage => ${errorStage}"
    echo "Error taraget => ${target}"
    echo "Error message => ${exceptionMessage}"
}
