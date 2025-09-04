import groovy.json.JsonOutput

def call(Map args) {
    init(args)
    checkRequiredFiles()

    pipeline {
        agent { label 'master' }
        

        environment {
            ANSIBLE_HOST_KEY_CHECKING = "False" //SSH 초기 접속 문제 회피
            ANSIBLE_CONFIG = "/etc/ansible/ansible_org.cfg"
        }

        stages {
            stage("Target server python check") {
                steps {
                    echo "\n### Start [Detect Python Interpreters] ###"
                    detectPython()
                    echo "End [Detect Python Interpreters]"
                }
            }

            stage("Syntax Check") {
                steps {
                    echo "\n### Start [Syntax Check] ###"
                    sh """
                        ansible-playbook --syntax-check ${playbookPath}
                    """
                    echo "End [Syntax Check]"
                }
            }
            
            stage("Run Playbook") {
                steps {
                    echo "\n### Start [Run Playbook] ###"
                    script {
                        targetHosts.each { host ->
                            stage("${host}") {
                                sh """
                                    ansible-playbook -i ${inventoryPath} ${playbookPath} --limit ${host} -e '{\"certs\": ${certInfo}}'
                                """
                            }

                        }
                    }
                    echo "End [Run Playbook]"
                }
            }

        }
    }
}

def certList
def certInfo
def targetHosts
String inventoryPath 
String playbookPath

def init(Map args) {
    certList = []
    certInfo = []
    targetHosts = []

    inventoryPath = ""
    playbookPath = ""

    node {
        String workspacePath = sh(script: "pwd", returnStdout: true).trim()
        String libPath = new File(workspacePath).getParent()        

        //ansible-inventory 경로
        inventoryPath = libPath + "/workspace@libs/commons/resources/inventories/${args.profile}/was.yml"


        //ansible-playbook 경로
        playbookPath = libPath + "/workspace@libs/commons/resources/ansible-playbook/javaCertPatch.yml"

        //인증서 경로
        args.cert.each { certFile -> 
            String certSrc = libPath + "/workspace@libs/commons/resources/etc/cacerts/" + certFile
            String certDest = "{{ jdk_base }}/" + certFile
            String certAlias = certFile.replaceAll(/\.crt$/, '')

            certList.add([cert_src: certSrc, cert_dest: certDest, alias: certAlias])
        }

        //List to Json 변환
        certInfo = JsonOutput.toJson(certList)

        //Get host
        def rawHost = args.host
        if (rawHost instanceof String) {
            targetHosts = rawHost == "all" ? getAllGroups() : [rawHost]
        } else if (rawHost instanceof List) {
            targetHosts = rawHost.contains("all") ? getAllGroups() : rawHost
        } else {
            error "[ERROR] 'host' 인자는 String 또는 List 형식이어야 합니다."
        }

        print(targetHosts)
    }
}

def getAllGroups() {
    def inventoryMap = readYaml file: inventoryPath
    def children = inventoryMap?.all?.children ?: [:]
    return children.keySet() as List
}


// checkRequiredFiles() 함수: 필수 파일이 존재하는지 체크 (파일 없으면 error로 Pipeline 종료)
def checkRequiredFiles() {
    node {
        // inventoryPath 체크
        if (sh(script: "[ -f '${inventoryPath}' ] || [ -d '${inventoryPath}' ]", returnStatus: true) != 0) {
            error "[ERROR] inventoryPath 파일/디렉토리가 존재하지 않습니다: ${inventoryPath}"
        }
        // playbookPath 체크
        if (sh(script: "[ -f '${playbookPath}' ] || [ -d '${playbookPath}' ]", returnStatus: true) != 0) {
            error "[ERROR] playbookPath 파일/디렉토리가 존재하지 않습니다: ${playbookPath}"
        }
        // 각 인증서 파일 체크
        // JSON 변환 전 certInfo는 이미 JSON 문자열이므로, 원래의 파일명을 args.cert를 이용해 체크
        certList.each { certFile ->
            String certSrc = certFile.cert_src
            if (sh(script: "[ -f '${certSrc}' ] || [ -d '${certSrc}' ]", returnStatus: true) != 0) {
                error "[ERROR] 인증서 파일이 존재하지 않습니다: ${certSrc}"
            }
        }
    }
}

def detectPython() {
    node {
        def inventoryMap = readYaml file: inventoryPath

        inventoryMap.all.children.each { groupName, groupData ->
            groupData.hosts.each { hostName, hostData ->
                def ip = hostData.ansible_host
                def user = hostData.ansible_user
                def password = hostData.ansible_password

                def result = sh(script: """
                    sshpass -p '${password}' ssh -o ConnectTimeout=10 -o StrictHostKeyChecking=no ${user}@${ip} 'which python3 || which python'
                """, returnStdout: true).trim()

                if (result) {
                    hostData.ansible_python_interpreter = result
                    echo "[INFO] ${hostName} => Python Interpreter: ${result}"
                } else {
                    echo "[WARN] ${hostName} => Python Interpreter not found"
                }
            }
        }

        def tmpYaml = "${inventoryPath}.tmp"
        writeYaml file: tmpYaml, data: inventoryMap
        sh "mv -f '${tmpYaml}' '${inventoryPath}'"
    }
}
